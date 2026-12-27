"""Private actual MyFM small directory copy and open task-row qualification.
Run only in the isolated native compositor harness; an owned Linux file lease
holds the real cp open without fabricating task or mutation receipts.
"""
import fcntl, json, os, pathlib, signal, socket, stat, struct, subprocess, sys, time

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
    ctl=pathlib.Path(os.environ["XDG_RUNTIME_DIR"])/("mywm-"+os.environ["WAYLAND_DISPLAY"]+".ctl")
    assert ctl.is_socket() and ctl.resolve()==ctl
    wm_pid=int(os.environ["MYFM_PRIVATE_WM_PID"]);assert wm_pid>0
    def ipc(action,**args):
        with socket.socket(socket.AF_UNIX,socket.SOCK_STREAM) as sock:
            sock.settimeout(2);sock.connect(str(ctl))
            pid,uid,_=struct.unpack("3i",sock.getsockopt(socket.SOL_SOCKET,socket.SO_PEERCRED,12))
            assert pid==wm_pid and uid==os.getuid()
            sock.sendall(json.dumps(dict(action=action,**args)).encode()+b"\n")
            data=b"";deadline=time.monotonic()+3
            while b"\n" not in data:
                remaining=deadline-time.monotonic();assert remaining>0 and len(data)<65536
                sock.settimeout(remaining);chunk=sock.recv(min(4096,65536-len(data)));assert chunk
                data+=chunk
            reply=json.loads(data.split(b"\n",1)[0]);assert reply["ok"],reply
            return reply["result"]
    def click_when_ready(name):
        ready=fixture/name
        if not ready.is_file() or ready.is_symlink():return False
        try:info=json.loads(ready.read_text())
        except (ValueError,OSError):return False
        windows=[w for w in ipc("windows") if w.get("rect")]
        if len(windows)!=1:return False
        x,y,width,height=windows[0]["rect"]
        if (width,height)!=(info["width"],info["height"]):return False
        assert 0<=info["x"]<width and 0<=info["y"]<height
        ipc("pointer",x=x+info["x"],y=y+info["y"])
        ipc("button",code=272,pressed=True)
        try:time.sleep(.05)
        finally:ipc("button",code=272,pressed=False)
        return True
    # Real normal pointer activation before asking the GUI to report
    # active/exposed readiness. The private fixture owns the sole client,
    # whose synthetic destination is initially empty (blank grid lower right).
    assert not [w for w in ipc("windows") if w.get("rect")]
    activation_geometry={}
    def activate_when_mapped(proc):
        windows=[w for w in ipc("windows") if w.get("rect")]
        if len(windows)!=1:return False
        assert proc.poll() is None and windows[0].get("parent") is None and not windows[0].get("modal")
        w=windows[0];x,y,width,height=w["rect"]
        # Smithay exposes a small initial geometry before the first
        # toplevel configure is acknowledged. Wait for a settled real
        # client rect rather than clicking an uncommitted geometry.
        if width<500 or height<300:return False
        old=activation_geometry.get("rect")
        now=(x,y,width,height,w["id"])
        if old!=now:
            activation_geometry.update(rect=now,since=time.monotonic());return False
        if time.monotonic()-activation_geometry["since"]<.15:return False
        point=(x+width-40,y+height-40)
        ipc("pointer",x=point[0],y=point[1]);ipc("button",code=272,pressed=True)
        try:time.sleep(.05)
        finally:ipc("button",code=272,pressed=False)
        after=[v for v in ipc("windows") if v.get("rect")]
        assert len(after)==1 and after[0]["id"]==w["id"]
        with (fixture/"activation-click.json").open("x") as f:
            json.dump(dict(before=w,after=after[0],point=point,gui_pid=proc.pid),f,sort_keys=True);f.flush();os.fsync(f.fileno())
        return True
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
                deadline=time.monotonic()+16;break_seen=False;receipt=None;opened=False;activated=False
                while time.monotonic()<deadline and proc.poll() is None:
                    if not activated:activated=activate_when_mapped(proc)
                    if activated and not opened:opened=click_when_ready("open-ready")
                    if not break_seen:
                        break_seen=signal.sigtimedwait(allowed,0) is not None
                    if marker.is_file() and not marker.is_symlink():
                        try:receipt=json.loads(marker.read_text())
                        except (ValueError,OSError):pass
                    if break_seen and receipt is not None:break
                    time.sleep(.02)
                assert proc.poll() is None and activated and opened and break_seen and receipt is not None,(proc.poll(),activated,opened,break_seen,receipt)
                assert receipt["state"]=="Running" and receipt["activity"]=="Copying" and receipt["task"]>0 and receipt["pid"]>0
                assert not result.exists()
                fcntl.fcntl(held,fcntl.F_SETLEASE,fcntl.F_UNLCK);leased=False
                dismissed=reopened=False;deadline=time.monotonic()+16
                while time.monotonic()<deadline and proc.poll() is None:
                    if not dismissed:dismissed=click_when_ready("dismiss-ready")
                    if dismissed and not reopened:reopened=click_when_ready("reopen-ready")
                    time.sleep(.02)
                assert dismissed and reopened and proc.wait(timeout=2)==0,(dismissed,reopened,proc.poll())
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
