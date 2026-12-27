# Runtime-only private Qt test environment

Use a reviewed copy of `native_test_env.py` for **already built** offscreen Qt
fixture executables. The caller supplies a disk-backed, owned mode-0700 root
with no symlink ancestors and the approved absolute executable argv. Root paths
use only ASCII letters, digits, slash, dot, hyphen and underscore; D-Bus
address delimiters, percent escapes, whitespace and overlong socket paths
are rejected rather than interpreted as endpoint syntax.

```sh
python3 -I -B /trusted/native_test_env.py --root "$private_run" --scale 1.25 -- /inputs/widget-fixture
python3 -I -B /trusted/native_test_env.py --root "$private_run" --profile term-private-bus -- /inputs/pane-lifetime
```

The helper constructs a clean environment, private HOME/TMP/XDG subdirectories,
offscreen QPA and absent session/system socket addresses. The explicitly
selected Term profile uses the stock `/usr/bin/dbus-run-session` executable and
the fixed Term test-bus flag; the system bus remains absent. The optional fixed
scale and reviewed MyTed flags are not arbitrary environment assignments.
A screenshot target must be a new file inside the root. No shell evaluation,
host environment inheritance, fallback display, or automatic cleanup occurs.
The caller may reuse the same root for a deliberately related recovery/IPC pair.

This is environment setup only, **not** a security boundary or test result.
Keep the independent executable/source pins, process/namespace, resource and
receipt controls in the existing [qualification runner](qualify.md).
For Wayland use MyWM's existing authenticated private headless fixture; MyVid's
dedicated private audio/sink verification remains separate. Never replace
those guards with this helper. Keep compiler invocations outside this runtime
environment, preserving accepted toolchain caches.

Run only the pure environment-plan tests with:

```sh
python3 -B scripts/test_native_test_env.py -v
```

The tests inspect plans and synthetic directory metadata. They never launch Qt,
D-Bus, a compositor or the user application. Adopt through an independently
reviewed immutable helper/manifest pin; do not execute an unverified download.
