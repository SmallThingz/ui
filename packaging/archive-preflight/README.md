# Ordinary-user archive preflight

This host-only verifier is for exact, public desktop application packages built
with Pacman/makepkg. It complements root package checks: a root check can read
permission-restricted files and miss an app executable or license that an
ordinary installed user cannot open.

It does not install packages, execute their files, write to the live package
database or repair permissions. It is not bundled into app runtimes. Build
or release qualification can use one pinned checkout of this tool instead
of copying it into every application's runtime or source tree.

## Inputs and invocation

The calling qualification harness must first install the exact archive into
an **owned, disposable** Pacman root, inside a distinct mount namespace.
The standard fixture layout is an explicit bind mount under `/tmp` or
`/work`, with these sibling paths:

- `installed/`: the private installed payload, never the real system root
- `db/`: the corresponding private Pacman database
- `pacman.conf`: the fixture's explicit configuration

The fixture parent, Pacman local DB and package archive need to be readable
by the actual ordinary test UID. Do not chmod the package-owned payload to
make tests pass. Use the actual archive as built. Supply its expected SHA-256
from the artifact receipt, not a substituted/unpinned file.

Capture the original mount namespace ID outside the isolated harness:

```sh
parent_mnt_ns=$(readlink /proc/self/ns/mnt)
```

After the harness has entered its private mount namespace and installed the
archive, invoke the verifier as the real ordinary UID with no retained
capabilities. For example, from the harness's privileged setup process:

```sh
setpriv --reuid="$test_uid" --regid="$test_gid" --clear-groups \
  --bounding-set=-all --inh-caps=-all --ambient-caps=-all \
  --no-new-privs \
  python3 -B /path/to/verify-ordinary-archive.py \
    --archive "$exact_archive" --sha256 "$expected_sha256" \
    --root /tmp/fixture/installed --db /tmp/fixture/db \
    --config /tmp/fixture/pacman.conf \
    --parent-mnt-ns "$parent_mnt_ns"
```

The caller owns namespace setup, dependency resolution, exact artifact pins
and cleanup. For suite packages, resolve the full dependency closure or
explicitly verify already-installed dependencies before the test. This
tool deliberately has no `--nodeps`, install or automatic repair mode.

## What it proves

The verifier streams the SHA-pinned zstd package, checks its package
identity/version against the private Pacman database, compares the archived
modes/owners, verifies symlink and hardlink identities, and opens and hashes
every ordinary package-owned regular file without following symlink leaves
or indirect parents. It checks the public app package policy:

- directories under `usr/share/licenses/`: mode 0755 and ordinary traversal/read access;
- regular files under that directory: mode 0644 and exact bytes;
- regular executables under `usr/bin/`: mode 0755 and ordinary execution access.

It then runs the actual ordinary-user `pacman -Qkk` against the private
database. The JSON result contains specific failure paths and error numbers,
never file contents. Exit 0 means all checks passed; exit 1 means at least
one check failed. File counts describe checks performed, including attempts
which fail on a negative fixture.

This policy intentionally targets ordinary-readable application packages,
not arbitrary operating-system packages with legitimate private or special
permission files. It does not weaken ownership or access restrictions, and
it does not replace runtime/ABI tests.

For personal-only local packages which use an external lossless notice
store, verify the separate immutable notice record and every referenced
compressed object against the original notice bytes or the artifact-bound
notice index. The ordinary archive check cannot establish preservation of
files intentionally kept outside the archive. Default distributable
packages must retain their required license notices.
