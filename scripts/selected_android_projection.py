#!/usr/bin/python3
"""Authentic Git-selected Android consumer projection; never fetch or execute Git blobs."""
import argparse, ctypes, errno, fcntl, hashlib, json, os, pathlib, re, shutil, stat, subprocess, sys, tempfile
if sys.flags.optimize:
    raise RuntimeError("optimized Python forbidden")
P = pathlib.Path
ROOT_FILES = (
    "LICENSE.txt", "build.gradle", "settings.gradle", "gradle.properties",
    "gradle/native-screen.gradle", "docs/provenance.md",
    "scripts/foreground-resource-exporter/ExportNativeForegroundResources.kt",
    "scripts/generate_native_launcher_plate.py",
)
ROOT_TREES = ("src/main", "platform/android/tree-observation/src/main", "docs/resource-provenance")
HEX40 = re.compile(r"[0-9a-f]{40}\Z")
HEX64 = re.compile(r"[0-9a-f]{64}\Z")
APP = re.compile(r"[a-z][a-z0-9-]*\Z")
NOTICE = re.compile(r"(?:LICENSE|LICENCE|NOTICE|COPYING|ORIGIN|SOURCE|PROVENANCE)(?:[._-].*)?\Z", re.I)

def sha(data):
    return hashlib.sha256(data).hexdigest()

def require(condition, message):
    if not condition:
        raise ValueError(message)

def checked_absolute(path, exists=True):
    path=P(path)
    require(path.is_absolute() and str(path)==str(path.resolve(strict=exists)), "noncanonical absolute path")
    return path

def safe_rel(path):
    rel=pathlib.PurePosixPath(path)
    require(isinstance(path,str) and str(rel)==path and not rel.is_absolute() and
            all(x not in ('','.','..') for x in rel.parts) and
            not any(ord(c)<32 or ord(c)==127 or c=='\\' for c in path), "unsafe relative path")
    return rel

def canonical(value):
    return (json.dumps(value,sort_keys=True,separators=(",",":"),ensure_ascii=False)+"\n").encode('utf-8')

def app_names(text):
    names=text.split(',')
    require(names and len(names)==len(set(names)) and all(APP.fullmatch(x) for x in names), "explicit distinct application list required")
    require(not {'all','reverb'} & set(names), "whole/brand projection is not an owned consumer selection")
    return sorted(names)

class Git:
    def __init__(self, repo, commit, tree):
        self.repo=checked_absolute(repo)
        require(self.repo.is_dir() and HEX40.fullmatch(commit) and HEX40.fullmatch(tree), "exact Git commit/tree required")
        self.commit=commit
        self.tree=tree
        self.env={k:v for k,v in os.environ.items() if not k.startswith('GIT_')}
        self.env.update(GIT_NO_REPLACE_OBJECTS='1',GIT_NO_LAZY_FETCH='1',GIT_TERMINAL_PROMPT='0',
                        GIT_CONFIG_NOSYSTEM='1',GIT_CONFIG_GLOBAL='/dev/null')
        require(self.call('rev-parse',commit+'^{commit}').decode().strip()==commit and
                self.call('rev-parse',commit+'^{tree}').decode().strip()==tree, "Git commit/tree mismatch")
    def call(self,*args):
        return subprocess.check_output(['/usr/bin/git','--no-replace-objects','-c','protocol.allow=never','--git-dir='+str(self.repo),
                *args],env=self.env,stderr=subprocess.DEVNULL,timeout=60)
    def listing(self,*paths,recursive=False):
        args=['ls-tree','-z']
        if recursive:args.append('-r')
        args+=[self.commit,'--',*paths]
        rows=[]
        for line in self.call(*args).split(b'\0'):
            if not line:continue
            meta,name=line.split(b'\t',1);mode,kind,blob=meta.decode('ascii').split()
            name=name.decode('utf-8','strict');safe_rel(name)
            require(HEX40.fullmatch(blob), "unsupported Git object format")
            rows.append(dict(path=name,mode=mode,kind=kind,blob=blob))
        return rows
    def blob(self,row):
        require(row['kind']=='blob' and row['mode'] in ('100644','100755'), "nonregular selected Git path")
        raw=self.call('cat-file','blob',row['blob'])
        require(hashlib.sha1(b'blob '+str(len(raw)).encode()+b'\0'+raw).hexdigest()==row['blob'], "Git blob hash mismatch")
        return raw
    def blobs(self,rows):
        # One private Git reader for the whole exact selected roster; no
        # repeated process launch or second Git-data pass during cold import.
        proc=subprocess.Popen(['/usr/bin/git','--no-replace-objects','-c','protocol.allow=never','--git-dir='+str(self.repo),'cat-file','--batch'],
                              env=self.env,stdin=subprocess.PIPE,stdout=subprocess.PIPE,stderr=subprocess.DEVNULL)
        try:
            for row in rows:
                require(row['kind']=='blob' and row['mode'] in ('100644','100755'), "nonregular selected Git path")
                proc.stdin.write((row['blob']+'\n').encode('ascii'));proc.stdin.flush()
                head=proc.stdout.readline(256).decode('ascii').split()
                require(len(head)==3 and head[:2]==[row['blob'],'blob'] and head[2].isdigit(),"invalid batch blob header")
                size=int(head[2]);raw=proc.stdout.read(size)
                require(len(raw)==size and proc.stdout.read(1)==b'\n' and hashlib.sha1(b'blob '+str(size).encode()+b'\0'+raw).hexdigest()==row['blob'],"Git batch blob hash mismatch")
                yield row,raw
            proc.stdin.close();require(proc.stdout.read(1)==b'' and proc.wait(timeout=60)==0,"Git batch terminal failure")
        finally:
            if proc.poll() is None:
                proc.kill();proc.wait(timeout=10)
            if not proc.stdin.closed:proc.stdin.close()
            proc.stdout.close()

def literal_dependencies(build):
    lines=re.findall(r"(?m)^\s*def adapterDependencies = \[(.*)\]\s*$",build)
    require(len(lines)==1, "unknown Android adapter dependency declaration")
    text=lines[0].strip()
    if text==':':
        return {}
    value={}
    while text:
        item=re.match(r"([a-z][a-z0-9-]*):\s*\[([^\]]*)\]\s*(,|$)",text)
        require(item is not None, "unsupported dependency literal")
        name,raw,sep=item.groups()
        names=[] if not raw.strip() else [s.strip() for s in raw.split(',')]
        require(name not in value and all(re.fullmatch(r"'[a-z][a-z0-9-]*'",n) for n in names), "unsupported dependency member")
        members=[n[1:-1] for n in names]
        require(len(members)==len(set(members)), "duplicate dependency")
        value[name]=sorted(members)
        text=text[item.end():].strip()
        require(bool(text)==bool(sep), "dependency delimiter mismatch")
    return value

def closure(requested,known,deps):
    require(set(requested)<=set(known), "unknown application selection")
    found=set(requested);todo=list(requested)
    while todo:
        item=todo.pop()
        for dep in deps.get(item,()):
            require(dep in known, "declared dependency missing from official tree")
            require(dep!='reverb', "declared UI dependency still requires excluded Reverb adapter")
            if dep not in found:found.add(dep);todo.append(dep)
    return sorted(found)

def inventory(git,requested):
    requested=app_names(','.join(requested))
    root=git.listing('build.gradle')
    require(len(root)==1 and root[0]['path']=='build.gradle', "root build source missing")
    deps=literal_dependencies(git.blob(root[0]).decode('utf-8'))
    known=[]
    # Only tree metadata of other adapter roots. No contents from unselected adapters.
    for row in git.listing('applications'):
        require(row['kind']=='tree' and row['path']=='applications', "application tree missing")
    for line in git.call('ls-tree','-z',git.commit+':applications').split(b'\0'):
        if not line:continue
        meta,name=line.split(b'\t',1)
        mode,kind,_=meta.decode('ascii').split();name=name.decode('utf-8')
        if mode=='040000' and kind=='tree' and APP.fullmatch(name):
            tree=git.listing('applications/'+name+'/src/main')
            if len(tree)==1 and tree[0]['kind']=='tree':known.append(name)
    require(known and len(known)==len(set(known)), "known adapter metadata missing")
    known=sorted(known);require(set(deps)<=set(known), 'declared adapter missing from official tree');selected=closure(requested,known,deps)
    prefixes=(*ROOT_TREES,*(f'applications/{app}/src/main' for app in selected))
    rows=git.listing(*ROOT_FILES,*prefixes,recursive=True)
    by={r['path']:r for r in rows};require(len(by)==len(rows), "duplicate selected path")
    require(set(ROOT_FILES)<=set(by), "required root build/provenance input missing")
    for prefix in prefixes:
        require(any(p.startswith(prefix+'/') for p in by), "empty selected root: "+prefix)
    # Notices outside selected src/main are metadata-filtered; no unselected contents.
    for app in selected:
        for row in git.listing('applications/'+app,recursive=True):
            if NOTICE.fullmatch(pathlib.PurePosixPath(row['path']).name):
                by.setdefault(row['path'],row)
    for path,row in sorted(by.items()):
        require(path in ROOT_FILES or any(path.startswith(pre+'/') for pre in prefixes) or
                (any(path.startswith('applications/'+app+'/') for app in selected)
                 and NOTICE.fullmatch(pathlib.PurePosixPath(path).name)), "unselected path")
        require(row['kind']=='blob' and row['mode'] in ('100644','100755'),"nonregular selected Git path")
    meta=dict(schema=3,scope="android-consumer-production",revision=git.commit,tree=git.tree,
                requested=requested,selected=selected,known_adapters=known,adapter_dependencies=deps,
                source_roots=list(prefixes))
    return meta,[row for path,row in sorted(by.items())]

def declaration(git,requested):
    meta,rows=inventory(git,requested)
    meta['files']=[dict(path=row['path'],mode=row['mode'],blob=row['blob'],bytes=len(raw),sha256=sha(raw))
                   for row,raw in git.blobs(rows)]
    return meta

def verify_manifest(path,digest,revision,tree,apps):
    path=checked_absolute(path);require(stat.S_ISREG(path.lstat().st_mode) and HEX64.fullmatch(digest), "manifest must be regular and pinned")
    raw=path.read_bytes();require(sha(raw)==digest, "manifest digest mismatch")
    m=json.loads(raw)
    require(raw==canonical(m) and set(m)=={'schema','scope','revision','tree','requested','selected','known_adapters','adapter_dependencies','source_roots','files'}, "noncanonical manifest")
    require(m['schema']==3 and m['scope']=='android-consumer-production' and m['revision']==revision and m['tree']==tree and HEX40.fullmatch(revision) and HEX40.fullmatch(tree), "manifest authority mismatch")
    requested=app_names(apps);known=m['known_adapters'];deps=m['adapter_dependencies']
    require(type(known) is list and known==sorted(set(known)) and all(APP.fullmatch(x) for x in known) and type(deps) is dict and set(deps)<=set(known) and all(type(v) is list and v==sorted(set(v)) and all(x in known for x in v) for v in deps.values()), 'invalid official adapter metadata')
    require(m['requested']==requested and m['selected']==closure(requested,m['known_adapters'],m['adapter_dependencies']), "selection mismatch")
    require(m['source_roots']==[*ROOT_TREES,*(f'applications/{a}/src/main' for a in m['selected'])], "source root mismatch")
    files=m['files'];paths=[r['path'] for r in files];require(paths==sorted(set(paths)) and set(ROOT_FILES)<=set(paths), "missing/duplicate/unordered selected files")
    require(all(any(path.startswith(prefix+'/') for path in paths) for prefix in m['source_roots']), 'selected source root omitted')
    for r in files:
        require(set(r)=={'path','mode','blob','bytes','sha256'} and r['mode'] in ('100644','100755') and
                HEX40.fullmatch(r['blob']) and HEX64.fullmatch(r['sha256']) and type(r['bytes']) is int and r['bytes']>=0,"invalid selected row")
        p=str(safe_rel(r['path']))
        require(p in ROOT_FILES or any(p.startswith(pre+'/') for pre in m['source_roots']) or
                (any(p.startswith('applications/'+app+'/') for app in m['selected']) and NOTICE.fullmatch(pathlib.PurePosixPath(p).name)), "manifest path outside selection")
    return m

def fsync_dir(path):
    fd=os.open(path,os.O_RDONLY|os.O_DIRECTORY|os.O_NOFOLLOW)
    try:os.fsync(fd)
    finally:os.close(fd)

def write_new(path,data,mode):
    fd=os.open(path,os.O_WRONLY|os.O_CREAT|os.O_EXCL|os.O_NOFOLLOW,mode)
    with os.fdopen(fd,'wb') as f:
        os.fchmod(f.fileno(),mode);f.write(data);f.flush();os.fsync(f.fileno())

def verify_tree(root,m):
    root=checked_absolute(root);require(root.is_dir(),"selected source root missing")
    expected={r['path']:r for r in m['files']};actual=set();dirs=set()
    expected_dirs={str(x) for n in expected for x in pathlib.PurePosixPath(n).parents if str(x)!='.'}
    for parent,sub,files in os.walk(root,followlinks=False):
        for name in sub:
            p=P(parent)/name;s=p.lstat();require(stat.S_ISDIR(s.st_mode) and p.resolve()==p,"nonregular selected directory")
            dirs.add(p.relative_to(root).as_posix())
        for name in files:
            p=P(parent)/name;n=p.relative_to(root).as_posix();require(n in expected,"unexpected selected file: "+n)
            s=p.lstat();row=expected[n]
            require(stat.S_ISREG(s.st_mode) and p.resolve()==p and stat.S_IMODE(s.st_mode)==int(row['mode'][3:],8) and s.st_size==row['bytes'],"selected file mode/type/size mismatch")
            fd=os.open(p,os.O_RDONLY|os.O_NOFOLLOW|os.O_CLOEXEC)
            with os.fdopen(fd,'rb') as f:
                opened=os.fstat(f.fileno());require((opened.st_dev,opened.st_ino,opened.st_size)==(s.st_dev,s.st_ino,s.st_size),"selected file changed during verification")
                require(hashlib.file_digest(f,'sha256').hexdigest()==row['sha256'],"selected digest mismatch: "+n)
            actual.add(n)
    require(actual==set(expected) and dirs==expected_dirs,"incomplete or extra selected tree")

def rename_noreplace(source,dest):
    # Linux owned cache publication must never replace even an empty directory.
    libc=ctypes.CDLL(None,use_errno=True);rename=libc.renameat2
    rename.argtypes=[ctypes.c_int,ctypes.c_char_p,ctypes.c_int,ctypes.c_char_p,ctypes.c_uint];rename.restype=ctypes.c_int
    if rename(-100,os.fsencode(source),-100,os.fsencode(dest),1)!=0:
        error=ctypes.get_errno();raise OSError(error,os.strerror(error),str(dest))

def materialize(git,m,dest):
    dest=checked_absolute(dest,False);require(dest.parent.is_dir(),"cache parent missing")
    parent=dest.parent.lstat();require(parent.st_uid==os.getuid() and not stat.S_IMODE(parent.st_mode)&0o022,"cache parent must be owner-controlled")
    lock=dest.with_name(dest.name+'.lock')
    fd=os.open(lock,os.O_RDWR|os.O_CREAT|os.O_NOFOLLOW|os.O_CLOEXEC,0o600)
    with os.fdopen(fd,'rb') as f:
        s=os.fstat(f.fileno());require(stat.S_ISREG(s.st_mode) and s.st_uid==os.getuid() and s.st_nlink==1 and stat.S_IMODE(s.st_mode)==0o600,"cache lock custody mismatch")
        fcntl.flock(f,fcntl.LOCK_EX)
        require((s.st_dev,s.st_ino)==(lock.lstat().st_dev,lock.lstat().st_ino),"cache lock replaced")
        meta,rows=inventory(git,m['requested'])
        require(meta=={k:v for k,v in m.items()if k!='files'} and
                [{k:row[k] for k in ('path','mode','blob')} for row in rows]==
                [{k:row[k] for k in ('path','mode','blob')} for row in m['files']],"Git selected declaration mismatch")
        if dest.exists():
            verify_tree(dest,m);return
        require(not dest.is_symlink(),"cache destination symlink")
        tmp=P(tempfile.mkdtemp(prefix='.'+dest.name+'.',dir=dest.parent))
        try:
            expected={row['path']:row for row in m['files']}
            for source,raw in git.blobs(rows):
                row=expected[source['path']]
                p=tmp/row['path'];p.parent.mkdir(parents=True,exist_ok=True,mode=0o700)
                require(len(raw)==row['bytes'] and sha(raw)==row['sha256'],"selected Git data mismatch")
                write_new(p,raw,int(row['mode'][3:],8))
            verify_tree(tmp,m)
            for parent,dirs,files in os.walk(tmp,topdown=False):fsync_dir(parent)
            require(not dest.exists() and not dest.is_symlink(),"cache appeared during export")
            rename_noreplace(tmp,dest);fsync_dir(dest.parent)
        finally:
            if tmp.exists():shutil.rmtree(tmp)

def main():
    parser=argparse.ArgumentParser()
    parser.add_argument('action',choices=('declare','materialize','verify'))
    parser.add_argument('--repo')
    parser.add_argument('--revision',required=True);parser.add_argument('--tree',required=True)
    parser.add_argument('--applications',required=True);parser.add_argument('--manifest',required=True)
    parser.add_argument('--manifest-sha256');parser.add_argument('--dest')
    args=parser.parse_args()
    if args.action=='declare':
        require(args.repo and not args.dest and not args.manifest_sha256,"declare args")
        m=declaration(Git(args.repo,args.revision,args.tree),app_names(args.applications))
        p=checked_absolute(args.manifest,False);raw=canonical(m)
        fd,name=tempfile.mkstemp(prefix='.'+p.name+'.',dir=p.parent);tmp=P(name)
        try:
            with os.fdopen(fd,'wb') as f:
                os.fchmod(f.fileno(),0o644);f.write(raw);f.flush();os.fsync(f.fileno())
            rename_noreplace(tmp,p);fsync_dir(p.parent)
        finally:
            if tmp.exists():tmp.unlink()
        print(sha(raw));return
    require(args.manifest_sha256 and args.dest,"pinned manifest and target required")
    m=verify_manifest(args.manifest,args.manifest_sha256,args.revision,args.tree,args.applications)
    if args.action=='materialize':
        require(args.repo,"authenticated Git object source required")
        materialize(Git(args.repo,args.revision,args.tree),m,args.dest)
    else:
        require(not args.repo,"warm verification performs no Git/network operation")
        verify_tree(args.dest,m)
    print("UI_SELECTED_SCHEMA3_EXACT")
if __name__=='__main__':main()
