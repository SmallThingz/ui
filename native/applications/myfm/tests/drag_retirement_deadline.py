#!/usr/bin/env python3
"""Real live Qt cleanup + Rust retirement. Arguments: myfm-core, drag_lease_retirement."""
import json
import os
from pathlib import Path
import subprocess
import sys
import tempfile
import time

def check(core, owner):
    with tempfile.TemporaryDirectory(prefix="myfm-retire-clock-") as directory:
        root = Path(directory).resolve()
        temp, runtime = root / "tmp", root / "runtime"
        for path in (temp, runtime):
            path.mkdir(mode=0o700)
        env = dict(os.environ, HOME=str(root), TMPDIR=str(temp), XDG_RUNTIME_DIR=str(runtime))
        for key in ("DISPLAY", "WAYLAND_DISPLAY", "WAYLAND_SOCKET"):
            env.pop(key, None)
        # Exercise the real 30 s watchdog, without special production time constants.
        result = subprocess.run([owner, core, "33000", "1", "live"], env=env,
                                input="\n", capture_output=True, text=True, timeout=72)
        assert result.returncode == 0, (result.returncode, result.stdout, result.stderr)
        record, outcome = result.stdout.splitlines()
        row, = json.loads(record)
        export = Path(row["path"])
        assert export.parent in (temp, runtime)
        assert outcome == "ARCHIVE_LIVE_CLEANUP_RESULT 1", outcome
        assert time.monotonic_ns() // 1_000_000 >= int(row["deadline"])
        assert not export.exists()
        print("PASS live retirement after a lease longer than the old process timeout")

if __name__ == "__main__":
    check(*(Path(arg).resolve(strict=True) for arg in sys.argv[1:]))
