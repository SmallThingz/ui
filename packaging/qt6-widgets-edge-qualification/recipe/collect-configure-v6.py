"""Host-only bounded receipt collector. Never read container-controlled paths before validation."""
import os,stat,pathlib as P,sys,hashlib as H
base=P.Path(sys.argv[1]);uid=os.getuid();total=0
def open_dir(name,parent=None):
 fd=os.open(name,os.O_RDONLY|os.O_DIRECTORY|os.O_NOFOLLOW,dir_fd=parent)
 st=os.fstat(fd);assert stat.S_ISDIR(st.st_mode) and st.st_uid==uid and stat.S_IMODE(st.st_mode)==0o700
 return fd
root=open_dir(base);host=open_dir('host',root);out=open_dir('out',root);ev=open_dir('evidence',out)
host_expected={'source.pin','input.sha256','image-digests.log','host-resources.log','container.log','container.status'}
expected=set('''gates.log keyring-init.log bootstrap-transition.log base-inventory.log target-names.log base-extras.log remove-plan.stderr remove-plan.log remove-transaction.log base-remaining.log signed-closure.log pkg-install.log toolchain-closure.log
git-fetch.log official-source.sha256 prepare.log prepared-source.diff buildenv-flags.log tools.log configure.log CMakeCache.txt
targets.log target-query.log graph.dot commands.canonical dry-plan.log graph.sha256 widgets-install.cmake
resource-estimate.log cgroup-final.log prior-config-comparison.log qualification.status'''.split())
def leaves(fd,allowed):
 names=set(os.listdir(fd));assert names<=allowed and len(names)<=64,(names-allowed);return names
hf=leaves(host,host_expected);ef=leaves(ev,expected)
def read(fd,name,limit):
 global total
 before=os.stat(name,dir_fd=fd,follow_symlinks=False)
 def regular(s):return stat.S_ISREG(s.st_mode) and s.st_uid==uid and s.st_nlink==1 and stat.S_IMODE(s.st_mode) in (0o600,0o644) and 0<=s.st_size<=limit
 def identity(s):return (s.st_dev,s.st_ino,s.st_mode,s.st_uid,s.st_nlink,s.st_size,s.st_mtime_ns,s.st_ctime_ns)
 assert regular(before)
 with os.fdopen(os.open(name,os.O_RDONLY|os.O_NONBLOCK|os.O_NOFOLLOW,dir_fd=fd),'rb') as f:
  a=os.fstat(f.fileno());assert identity(a)==identity(before) and regular(a)
  b=f.read(limit+1);assert len(b)==a.st_size and identity(os.fstat(f.fileno()))==identity(a)==identity(os.stat(name,dir_fd=fd,follow_symlinks=False))
 total+=len(b);assert total<=128*1024*1024
 return b
blobs={n:read(host,n,8*1024*1024) for n in sorted(hf)}
assert not set(blobs)&ef
blobs.update({n:read(ev,n,32*1024*1024) for n in sorted(ef)})
success=blobs.get('container.status')==b'0\n'
if success:
 assert hf==host_expected and ef==expected,(host_expected-hf,expected-ef)
 assert blobs['qualification.status']==b'QT_WIDGETS_EXACT_CONFIGURE_GRAPH_ONLY_NO_COMPILE\n'
 assert H.sha256(blobs['base-inventory.log']).hexdigest()=='d8ab4212ef78c63da26675c482ab484666866468d98b59a01b3fbe662d405415'
 assert H.sha256(blobs['remove-plan.log']).hexdigest()=='d0f4fceba787c162274a46d53bcc16ae4a7d99b4c410deeedff0f8ebf201595c'
 assert H.sha256(blobs['base-remaining.log']).hexdigest()=='b47a101d43340cafa7454ddbc773ea7dd696f91f8a30eddea9fc4b4577451036'
 assert H.sha256(blobs['base-extras.log']).hexdigest()=='cad8923204794788e454e3af61f3b6b0c49902d0507be3aabfd3fede63f4bb4b'
 assert H.sha256(blobs['target-names.log']).hexdigest()=='bbdb2058aaccd96dfa10bcff09c899e4830571837641bb2eb067bfdc1735c96d'
 assert blobs['bootstrap-transition.log']==b'base-inventory begin\nbase-inventory pass; exact 166/17/149\nremove-plan begin\nremove-plan pass; dependency-checked exact 17\nremove-transaction begin\nremove-transaction pass; exact 149\nsigned-closure begin\nsigned-closure pass; exact 319\n'
 assert H.sha256(blobs['toolchain-closure.log']).hexdigest()=='0f882e96573d3fbc0ab3102fefdf013060e13f0f9978439651f6fc3937692c04'
 assert H.sha256(blobs['signed-closure.log']).hexdigest()=='e0bc66a30ca4c945e92cfb74cadf83195bfe8c4b95a5f25e1405e2a7789d516b'
 assert H.sha256(blobs['buildenv-flags.log']).hexdigest()=='bc3f9f21a7bb5d7f70a97164d3afe8d9e02233e5cc9e4af3ed1227845303ddf1'
 assert b'SOURCE_DATE_EPOCH=1797067413\n' in blobs['tools.log']
 lines=blobs['cgroup-final.log'].decode('ascii').splitlines()
 def val(k):return lines[lines.index(k)+1]
 assert val('memory.max')=='8589934592' and val('memory.swap.max')=='0'
 assert 0<int(val('memory.peak'))<=8589934592
 q,p=map(int,val('cpu.max').split());assert q==4*p and p>0
 start=lines.index('memory.events')+1;end=lines.index('cpu.max')
 events=dict(line.split() for line in lines[start:end])
 assert events['oom']=='0' and events['oom_kill']=='0' and events.get('oom_group_kill','0')=='0'
 h=H.sha256(blobs['commands.canonical']).hexdigest()
 assert blobs['graph.sha256']==(h+'  /out/evidence/commands.canonical\n').encode()
else:
 # No candidate library or package should exist in this configure-only
 # phase. Preserve bounded known diagnostics, never convert failure to pass.
 assert not any(n.startswith('retained-') for n in blobs)
dest=base/'upload';dest.mkdir(mode=0o700)
for n,b in blobs.items():
 with (dest/n).open('xb') as f:f.write(b)
with (dest/'HOST_SHA256SUMS').open('x') as f:f.write(''.join(H.sha256(blobs[n]).hexdigest()+'  '+n+'\n' for n in sorted(blobs)))
print('QT_WIDGETS_CONFIGURE_HOST_RECEIPTS',len(blobs),total,'success',success)
