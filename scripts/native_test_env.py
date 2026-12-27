# SPDX-License-Identifier: Apache-2.0
"""Construct a private offscreen Qt fixture environment; not a sandbox."""
import argparse
import os
from pathlib import Path
import re
import stat

# Exact runtime flags of the reviewed MyTed integration fixture. No arbitrary
# inherited environment, shell assignment, loader, Qt or isolation overrides.
TEST_FLAGS = frozenset({
    "MYTED_ARCHIVE_SMOKE", "MYTED_CRASH_FIXTURE", "MYTED_FILE_DROP_COPY_SMOKE",
    "MYTED_FILE_SMOKE", "MYTED_HISTORY_SMOKE", "MYTED_INTERACTION_SMOKE",
    "MYTED_LARGE_SMOKE", "MYTED_LAYOUT_SMOKE", "MYTED_MANY_LINES_SMOKE",
    "MYTED_MAPPED_EDIT_SMOKE", "MYTED_PAGE_HISTORY_SMOKE",
    "MYTED_PHYSICAL_DELETE_SMOKE", "MYTED_RECOVERY_CHECK",
    "MYTED_RECOVERY_WRITE_PERF", "MYTED_RECOVERY_WRITE_SMALL",
    "MYTED_SCROLL_END_SMOKE", "MYTED_SCROLL_SMOKE", "MYTED_SEARCH_SMOKE",
    "MYTED_SMOKE", "MYTED_SPARSE_EDIT_SMOKE", "MYTED_SYNTAX_SMOKE",
    "MYTED_TAB_LIFETIME_SMOKE", "MYTED_UNDO_SPLICE_VISUAL",
    "MYTED_VIEWPORT_SYNTAX_SMOKE",
})
DIRECTORIES = ("home", "tmp", "runtime", "config", "cache", "data", "state")
SCALES = ("1", "1.25", "2")
PROFILES = ("offscreen", "term-private-bus")


def owned_directory(path: Path):
    st = path.lstat()
    if (not stat.S_ISDIR(st.st_mode) or st.st_uid != os.getuid()
            or stat.S_IMODE(st.st_mode) != 0o700):
        raise ValueError(f"expected owned mode-0700 directory: {path}")


def canonical_root(root: Path):
    root = Path(root)
    # D-Bus unix:path addresses interpret separators and percent escapes.
    # Restrict the root before constructing an address so its checked path
    # cannot differ from the endpoint parsed by the client library.
    if not root.is_absolute() or not re.fullmatch(r"[A-Za-z0-9/._-]+", str(root)):
        raise ValueError("fixture root must be a portable absolute ASCII path")
    if root.resolve(strict=True) != root:
        raise ValueError("fixture root must be an absolute nonsymlink path")
    owned_directory(root)
    return root


def absent(path: Path):
    if os.path.lexists(path):
        raise ValueError(f"expected absent private socket or output: {path}")


def build_launch(root, argv, *, profile="offscreen", scale=None, flags=(), screenshot=None):
    """Return the ordered executable argv and clean environment; never launch.

    The caller provides an independently reviewed executable, disk-backed
    private root and any outer namespace, resource or receipt controls.
    Reuse the same root for a deliberately related multi-process fixture only.
    No protection against a hostile concurrent writer is claimed.
    """
    root = canonical_root(root)
    if profile not in PROFILES or scale is not None and scale not in SCALES:
        raise ValueError("unsupported fixture profile or scale")
    argv = list(argv)
    if any(not isinstance(arg, str) or "\0" in arg for arg in argv):
        raise ValueError("invalid fixture argv")
    if not argv or not Path(argv[0]).is_absolute():
        raise ValueError("expected approved absolute executable argv")
    flags = tuple(flags)
    if len(flags) != len(set(flags)) or any(flag not in TEST_FLAGS for flag in flags):
        raise ValueError("unknown or repeated fixture flag")
    if profile == "term-private-bus" and (flags or screenshot is not None):
        raise ValueError("MyTed flags do not belong to the Term private bus profile")
    if screenshot is not None:
        screenshot = Path(screenshot)
        if (not screenshot.is_absolute() or not screenshot.is_relative_to(root)
                or screenshot == root or screenshot.parent.resolve(strict=True) != screenshot.parent):
            raise ValueError("screenshot must be a new file inside the private root")
        absent(screenshot)
    runtime = root / "runtime"
    session = runtime / "no-session-bus"
    system = runtime / "no-system-bus"
    if max(len(os.fsencode(session)), len(os.fsencode(system))) >= 104:
        raise ValueError("private socket path too long")

    # Validate existing children before creating missing ones. Never chmod an
    # existing directory or follow a symlink. A reviewed retained root can
    # intentionally share its state across the crash/IPC test processes.
    for name in DIRECTORIES:
        path = root / name
        if os.path.lexists(path):
            owned_directory(path)
    absent(session)
    absent(system)
    for name in DIRECTORIES:
        path = root / name
        if not os.path.lexists(path):
            path.mkdir(mode=0o700)
            # A restrictive ambient umask must not alter the private contract.
            path.chmod(0o700)
        owned_directory(path)

    env = {
        "PATH": "/usr/bin:/bin", "LC_ALL": "C.UTF-8", "TZ": "UTC",
        "HOME": str(root / "home"), "TMPDIR": str(root / "tmp"),
        "XDG_RUNTIME_DIR": str(runtime), "XDG_CONFIG_HOME": str(root / "config"),
        "XDG_CACHE_HOME": str(root / "cache"), "XDG_DATA_HOME": str(root / "data"),
        "XDG_STATE_HOME": str(root / "state"),
        "QT_QPA_PLATFORM": "offscreen",
        "DBUS_SESSION_BUS_ADDRESS": "unix:path=" + str(session),
        "DBUS_SYSTEM_BUS_ADDRESS": "unix:path=" + str(system),
    }
    if scale is not None:
        env["QT_SCALE_FACTOR"] = scale
    env.update((key, "1") for key in flags)
    if screenshot is not None:
        env["MYTED_DIALOG_SCREENSHOT"] = str(screenshot)
    if profile == "term-private-bus":
        env["MYTERM_PRIVATE_TEST_BUS"] = "1"
        argv = ["/usr/bin/dbus-run-session", "--", *argv]
    return argv, env


def main():
    parser = argparse.ArgumentParser(description=__doc__, allow_abbrev=False)
    parser.add_argument("--root", required=True, type=Path)
    parser.add_argument("--profile", choices=PROFILES, default="offscreen")
    parser.add_argument("--scale", choices=SCALES)
    parser.add_argument("--flag", action="append", choices=sorted(TEST_FLAGS), default=[])
    parser.add_argument("--screenshot", type=Path)
    parser.add_argument("argv", nargs=argparse.REMAINDER)
    args = parser.parse_args()
    if not args.argv or args.argv[0] != "--":
        parser.error("expected -- followed by approved absolute executable argv")
    try:
        argv, env = build_launch(args.root, args.argv[1:], profile=args.profile,
                                 scale=args.scale, flags=args.flag, screenshot=args.screenshot)
        os.execve(argv[0], argv, env)
    except (OSError, ValueError) as error:
        parser.error(str(error))


if __name__ == "__main__":
    main()
