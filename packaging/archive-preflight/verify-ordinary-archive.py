#!/usr/bin/python3
"""Verify one exact public-app package from an existing isolated pacman fixture.

Read-only: refuses host package roots and privileged callers. The caller owns
private installation/cleanup and provides exact archive SHA and original mount
namespace ID. No execution of package contents, no chmod or Qkk bypass.
All regular members are actually opened and hashed as the ordinary UID.
"""
from __future__ import annotations
import argparse
import errno
import hashlib
import json
import os
from pathlib import Path, PurePosixPath
import re
import stat
import subprocess
import tarfile

METADATA={".PKGINFO",".BUILDINFO",".MTREE",".INSTALL",".CHANGELOG"}
HEX=re.compile(r"^[0-9a-f]{64}$")

def sha_file(path):
    with path.open("rb") as f:return hashlib.file_digest(f,"sha256").hexdigest()

def safe_member(name):
    p=PurePosixPath(name)
    if p.is_absolute() or ".." in p.parts or not p.parts or "\x00" in name:
        raise ValueError("unsafe archive member")
    clean=p.as_posix()
    if clean=="." or not clean or any(c in clean for c in "\n\r"):
        raise ValueError("invalid archive member")
    return clean

def validate_isolated(args):
    if os.getuid()==0 or os.geteuid()!=os.getuid():
        raise ValueError("ordinary non-root UID required")
    status=Path("/proc/self/status").read_text()
    for key in ("CapEff","CapPrm"):
        if not re.search(rf"^{key}:\s+0+$",status,re.M):
            raise ValueError("ordinary caller retained capabilities")
    if not re.search(r"^NoNewPrivs:\s+1$",status,re.M):
        raise ValueError("NoNewPrivileges required")
    if not re.fullmatch(r"mnt:\[[0-9]+\]",args.parent_mnt_ns) or os.readlink("/proc/self/ns/mnt")==args.parent_mnt_ns:
        raise ValueError("explicit private mount namespace required")
    root=args.root.resolve(strict=True);db=args.db.resolve(strict=True);config=args.config.resolve(strict=True)
    f=root.parent
    if any(value.absolute()!=resolved for value,resolved in ((args.root,root),(args.db,db),(args.config,config))):
        raise ValueError("physical fixture paths required")
    if not (root.name=="installed" and db.name=="db" and db.parent==f and config==f/"pacman.conf"):
        raise ValueError("expected private installed/db/pacman.conf sibling paths")
    if not (f.is_relative_to("/tmp") or f.is_relative_to("/work")):
        raise ValueError("fixture must live under a private /tmp or /work mount")
    if not any(line.split(" - ",1)[0].split()[4]==str(f) for line in Path("/proc/self/mountinfo").read_text().splitlines()):
        raise ValueError("fixture root is not its own explicit mount")
    if root.samefile("/") or db.samefile("/var/lib/pacman") or not root.is_dir() or not db.is_dir():
        raise ValueError("host package root refused")
    return root,db,config

def read_archive(path,digest):
    if not HEX.fullmatch(digest) or sha_file(path)!=digest:
        raise ValueError("archive SHA256 differs")
    entries={};info=None
    with subprocess.Popen(["zstd","-dc","--",str(path)],stdout=subprocess.PIPE) as z:
        assert z.stdout is not None
        with tarfile.open(fileobj=z.stdout,mode="r|") as t:
            for member in t:
                name=safe_member(member.name)
                if name in METADATA:
                    if name==".PKGINFO":
                        if info is not None or not member.isfile() or member.size>262144:
                            raise ValueError("invalid package metadata")
                        f=t.extractfile(member);assert f is not None
                        info={}
                        for row in f.read().decode("utf-8").splitlines():
                            if " = " in row:
                                key,value=row.split(" = ",1);info.setdefault(key,[]).append(value)
                    continue
                if name in entries:raise ValueError(f"duplicate member: {name}")
                entry={"mode":member.mode&0o7777,"uid":member.uid,"gid":member.gid}
                if member.isfile():
                    f=t.extractfile(member);assert f is not None
                    entry.update(kind="file",size=member.size,sha256=hashlib.file_digest(f,"sha256").hexdigest())
                elif member.isdir():entry.update(kind="dir")
                elif member.issym():entry.update(kind="symlink",target=member.linkname)
                elif member.islnk():entry.update(kind="hardlink",target=safe_member(member.linkname))
                else:raise ValueError(f"unsupported archive member kind: {name}")
                entries[name]=entry
        if z.wait()!=0:raise ValueError("zstd archive stream failed")
    if info is None or len(info.get("pkgname",[]))!=1 or len(info.get("pkgver",[]))!=1:
        raise ValueError("package name/version missing or duplicate")
    name,version=info["pkgname"][0],info["pkgver"][0]
    if not re.fullmatch(r"[A-Za-z0-9][A-Za-z0-9._+%-]*",name):
        raise ValueError("invalid package name")
    # A tar hardlink must refer to another member, ultimately a regular file.
    for path,entry in entries.items():
        if entry["kind"]=="hardlink":
            seen={path};target=entry["target"]
            while True:
                if target in seen or target not in entries:raise ValueError(f"invalid hardlink: {path}")
                seen.add(target);other=entries[target]
                if other["kind"]=="file":
                    entry["size"]=other["size"];entry["sha256"]=other["sha256"];entry["regular_target"]=target;break
                if other["kind"]!="hardlink":raise ValueError(f"invalid hardlink: {path}")
                target=other["target"]
    if not entries:raise ValueError("empty package payload")
    return name,version,entries

def verify(root,db,config,name,version,entries):
    failures=[];files=dirs=links=executables=0
    def fail(kind,path,**details):failures.append({"kind":kind,"path":path,**details})
    for path,entry in sorted(entries.items()):
        target=root/path
        kind=entry["kind"]
        try:
            # Do not follow package symlinks as parents. A package may create
            # link leaves, but package payload verification never opens paths
            # outside the exact mounted installed root.
            parent=target.parent
            if parent.resolve(strict=True)!=parent:
                fail("indirect_parent",path);continue
            st=target.lstat()
        except OSError as e:
            fail("lstat",path,errno=e.errno);continue
        mode=stat.S_IMODE(st.st_mode)
        if (mode,st.st_uid,st.st_gid)!=(entry["mode"],entry["uid"],entry["gid"]):
            fail("archive_metadata_mismatch",path,expected_mode=oct(entry["mode"]),actual_mode=oct(mode),expected_uid=entry["uid"],actual_uid=st.st_uid,expected_gid=entry["gid"],actual_gid=st.st_gid)
        notice=path=="usr/share/licenses" or path.startswith("usr/share/licenses/")
        binary=path.startswith("usr/bin/") and kind in ("file","hardlink")
        if kind=="dir":
            dirs+=1
            if not stat.S_ISDIR(st.st_mode):fail("wrong_kind",path);continue
            if notice and (mode!=0o755 or not os.access(target,os.R_OK|os.X_OK)):
                fail("public_notice_directory_not_readable",path,mode=oct(mode))
        elif kind=="symlink":
            links+=1
            if not stat.S_ISLNK(st.st_mode) or os.readlink(target)!=entry["target"]:
                fail("symlink_mismatch",path)
        else:
            files+=1
            if not stat.S_ISREG(st.st_mode):fail("wrong_kind",path);continue
            if notice and mode!=0o644:fail("public_notice_file_mode",path,mode=oct(mode))
            if binary:
                executables+=1
                if mode!=0o755 or not os.access(target,os.X_OK):
                    fail("public_binary_not_executable",path,mode=oct(mode))
            if kind=="hardlink":
                try:
                    other=(root/entry["regular_target"]).lstat()
                    if (st.st_dev,st.st_ino)!=(other.st_dev,other.st_ino):
                        fail("hardlink_mismatch",path)
                except OSError as e:fail("hardlink_target",path,errno=e.errno)
            try:
                fd=os.open(target,os.O_RDONLY|os.O_NOFOLLOW|os.O_CLOEXEC|os.O_NONBLOCK)
                with os.fdopen(fd,"rb") as f:
                    opened=os.fstat(f.fileno())
                    if not stat.S_ISREG(opened.st_mode) or (opened.st_dev,opened.st_ino)!=(st.st_dev,st.st_ino):
                        fail("file_replaced_during_open",path);continue
                    h=hashlib.file_digest(f,"sha256").hexdigest()
                    if opened.st_size!=entry["size"] or h!=entry["sha256"]:
                        fail("file_bytes_mismatch",path)
            except OSError as e:fail("ordinary_open_hash_failed",path,errno=e.errno)
    pac=["/usr/bin/pacman","--root",str(root),"--dbpath",str(db),"--config",str(config),"--logfile",str(root.parent/"pacman.log")]
    identity=subprocess.run(pac+["-Q",name],capture_output=True,text=True)
    if identity.returncode or identity.stdout.strip()!=f"{name} {version}":
        fail("package_identity_mismatch",name,exit_code=identity.returncode)
    result=subprocess.run(pac+["-Qkk",name],capture_output=True,text=True)
    summary=[s for s in result.stdout.splitlines() if s.startswith(name+":") and "total files" in s]
    if result.returncode or len(summary)!=1 or not re.search(r"\b0 altered files$",summary[0]):
        fail("ordinary_qkk_failed",name,exit_code=result.returncode,summary=summary,warnings=result.stderr.splitlines()[:24])
    return {"package":name,"version":version,"ordinary_uid":os.getuid(),"files_open_checked":files,"directories_checked":dirs,"links_checked":links,"public_binaries_checked":executables,"qkk":summary,"failures":failures,"pass":not failures}

def main():
    p=argparse.ArgumentParser(description=__doc__)
    p.add_argument("--archive",type=Path,required=True);p.add_argument("--sha256",required=True)
    p.add_argument("--root",type=Path,required=True);p.add_argument("--db",type=Path,required=True);p.add_argument("--config",type=Path,required=True)
    p.add_argument("--parent-mnt-ns",required=True)
    a=p.parse_args()
    try:
        root,db,config=validate_isolated(a)
        name,version,entries=read_archive(a.archive.resolve(strict=True),a.sha256)
        report=verify(root,db,config,name,version,entries);report["archive_sha256"]=a.sha256
    except (OSError,ValueError,tarfile.TarError) as e:
        report={"pass":False,"failures":[{"kind":"fixture_or_archive_precondition","message":str(e)}]}
    print(json.dumps(report,sort_keys=True))
    return 0 if report["pass"] else 1
if __name__=="__main__":raise SystemExit(main())
