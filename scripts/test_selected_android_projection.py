"""Private synthetic Git algorithm fixture; not product app/build qualification."""
import hashlib,importlib.util,os,pathlib,subprocess,tempfile,unittest
P=pathlib.Path
spec=importlib.util.spec_from_file_location('selected_ui',P(__file__).with_name('selected_android_projection.py'))
ui=importlib.util.module_from_spec(spec);spec.loader.exec_module(ui)
class ProjectionTest(unittest.TestCase):
    def setUp(self):
        self.tmp=tempfile.TemporaryDirectory();self.root=P(self.tmp.name).resolve()
        self.repo=self.root/'repo';self.repo.mkdir(mode=0o700)
        self.env={k:v for k,v in os.environ.items() if not k.startswith('GIT_')}
        self.env.update(GIT_CONFIG_GLOBAL='/dev/null',GIT_CONFIG_NOSYSTEM='1',GIT_AUTHOR_NAME='Synthetic',
                        GIT_AUTHOR_EMAIL='fixture@example.invalid',GIT_COMMITTER_NAME='Synthetic',GIT_COMMITTER_EMAIL='fixture@example.invalid')
        self.git('init','-q')
        for n in ui.ROOT_FILES:self.file(n,b'owned synthetic input\n')
        self.file('build.gradle',b"def adapterDependencies = [control: ['reverb']]\n")
        for n in ui.ROOT_TREES:self.file(n+'/fixture.txt',b'owned root\n')
        self.file('applications/gallery/src/main/res/value.xml',b'gallery\n')
        self.file('applications/gallery/SOURCE.md',b'synthetic selected notice\n')
        self.file('applications/control/src/main/control.txt',b'control\n')
        self.file('applications/reverb/src/main/fixture.txt',b'excluded synthetic fixture\n')
        (self.repo/'applications/reverb/src/main/unselected-link').symlink_to('/not-a-real-source')
        os.chmod(self.repo/'scripts/generate_native_launcher_plate.py',0o755)
        self.commit()
    def tearDown(self):self.tmp.cleanup()
    def git(self,*args):
        return subprocess.check_output(['/usr/bin/git','-c','protocol.allow=never','-C',str(self.repo),*args],env=self.env,stderr=subprocess.DEVNULL)
    def file(self,name,data):
        p=self.repo/name;p.parent.mkdir(parents=True,exist_ok=True);p.write_bytes(data)
    def commit(self):
        self.git('add','-A');self.git('commit','-qm','Synthetic selected projection')
        self.rev=self.git('rev-parse','HEAD').decode().strip();self.tree=self.git('rev-parse','HEAD^{tree}').decode().strip()
        self.source=ui.Git(self.repo/'.git',self.rev,self.tree)
    def test_exact_selection_materialization_warm_and_tamper(self):
        manifest=ui.declaration(self.source,['gallery'])
        names={x['path'] for x in manifest['files']}
        self.assertIn('applications/gallery/SOURCE.md',names)
        self.assertFalse(any(x.startswith('applications/reverb/') or x.startswith('applications/control/') for x in names))
        path=self.root/'manifest.json';data=ui.canonical(manifest);path.write_bytes(data)
        m=ui.verify_manifest(path,hashlib.sha256(data).hexdigest(),self.rev,self.tree,'gallery')
        dest=self.root/'cache';ui.materialize(self.source,m,dest);ui.verify_tree(dest,m)
        ui.materialize(self.source,m,dest)
        actual=dest/'scripts/generate_native_launcher_plate.py'
        self.assertEqual(actual.stat().st_mode&0o777,0o755)
        extra=dest/'surprise';extra.mkdir()
        with self.assertRaises(ValueError):ui.verify_tree(dest,m)
        extra.rmdir()
        target=dest/'applications/gallery/src/main/res/value.xml';old=target.read_bytes();target.write_bytes(b'corrupt')
        with self.assertRaises(ValueError):ui.verify_tree(dest,m)
        self.assertEqual(target.read_bytes(),b'corrupt')
        target.write_bytes(old);target.unlink();target.symlink_to(self.repo/'applications/gallery/src/main/res/value.xml')
        with self.assertRaises(ValueError):ui.verify_tree(dest,m)
    def test_dependency_and_nonregular_fail_closed(self):
        with self.assertRaisesRegex(ValueError,'excluded Reverb'):ui.declaration(self.source,['control'])
        with self.assertRaises(ValueError):ui.app_names('all')
        with self.assertRaises(ValueError):ui.app_names('gallery,gallery')
        (self.repo/'applications/gallery/src/main/untrusted').symlink_to('/not-a-real-source')
        self.commit()
        with self.assertRaises(ValueError):ui.declaration(self.source,['gallery'])
    def test_no_replace_and_escape(self):
        a=self.root/'a';b=self.root/'b';a.mkdir();b.mkdir()
        with self.assertRaises(FileExistsError):ui.rename_noreplace(a,b)
        self.assertTrue(a.is_dir() and b.is_dir())
        for x in ('../escape','/absolute','a/../b','a\\b','a//b','./a'):
            with self.assertRaises(ValueError):ui.safe_rel(x)
if __name__=='__main__':unittest.main()
