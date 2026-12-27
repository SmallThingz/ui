"""Private actual MyFM small directory copy and open task-row qualification.
Run only in the isolated native compositor harness; an owned Linux file lease
holds the real cp open without fabricating task or mutation receipts.
"""
import fcntl, json, os, pathlib, signal, stat, subprocess, sys, time

def main():
    binary=pathlib.Path(sys.argv[1]).resolve(strict=True)
    fixture=pathlib.Path(sys.argv[2])
    root=binary.parent.parent
    assert fixture.is_absolute() and fixture.resolve()==fixture and fixture.parent==root/".tmp"
    assert not fixture.exists() and not fixture.is_symlink()
    assert os.environ.get("MYFM_PRIVATE_VISIBLE_BATCH_ROOT")==str(root)
    assert os.environ.get("WAYLAND_DISPLAY") and not os.environ.get("DISPLAY")
    assert os.environ.get("QT_QPA_PLATFORM")=="wayland"
    core=root/"target/release/myfm-core"
    assert core.is_file() and os.access(core,os.X_OK)
    fixture.mkdir(mode=0o700)
    source=fixture/"source";source.mkdir(mode=0o700)
    dest=fixture/"dest";dest.mkdir(mode=0o700)
    payload=source/"payload.txt";expected=b"myfm-private-visible-copy\n"
    payload.write_bytes(expected)
    marker=fixture/"row-running";result=dest/"source/payload.txt"
    allowed={signal.SIGIO}
    previous=signal.pthread_sigmask(signal.SIG_BLOCK,allowed)
    assert not signal.sigpending().intersection(allowed)
    proc=None
    try:
        with payload.open("r+b") as held, (fixture/"gui.log").open("xb") as log:
            fcntl.fcntl(held,fcntl.F_SETLEASE,fcntl.F_WRLCK)
            leased=True
            try:
                proc=subprocess.Popen([str(binary),str(dest),"--visible-batch-row-ui-test"],
                    env={**os.environ,"MYFM_VISIBLE_BATCH_FIXTURE":str(fixture)},
                    stdout=log,stderr=subprocess.STDOUT)
                deadline=time.monotonic()+10;break_seen=False;receipt=None
                while time.monotonic()<deadline and proc.poll() is None:
                    if not break_seen:
                        break_seen=signal.sigtimedwait(allowed,0) is not None
                    if marker.is_file() and not marker.is_symlink():
                        try:receipt=json.loads(marker.read_text())
                        except (ValueError,OSError):pass
                    if break_seen and receipt is not None:break
                    time.sleep(.02)
                assert proc.poll() is None and break_seen and receipt is not None,(proc.poll(),break_seen,receipt)
                assert receipt["state"]=="Running" and receipt["activity"]=="Copying" and receipt["task"]>0 and receipt["pid"]>0
                assert not result.exists()
                fcntl.fcntl(held,fcntl.F_SETLEASE,fcntl.F_UNLCK);leased=False
                assert proc.wait(timeout=12)==0
                assert payload.read_bytes()==result.read_bytes()==expected
                assert list(dest.iterdir())==[result.parent]
                log.flush();os.fsync(log.fileno())
            finally:
                if leased:fcntl.fcntl(held,fcntl.F_SETLEASE,fcntl.F_UNLCK)
                if proc is not None and proc.poll() is None:
                    proc.terminate()
                    try:proc.wait(timeout=3)
                    except subprocess.TimeoutExpired:proc.kill();proc.wait(timeout=3)
    finally:
        while signal.sigtimedwait(allowed,0) is not None:pass
        signal.pthread_sigmask(signal.SIG_SETMASK,previous)
    assert "MYFM_VISIBLE_REAL_BATCH_ROW_PASS" in (fixture/"gui.log").read_text()
    print("MYFM_VISIBLE_REAL_BATCH_NATIVE_PASS actual lease break, running and terminal visible row, exact ordinary copy",flush=True)

if __name__=="__main__":main()
