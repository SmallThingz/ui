# SPDX-License-Identifier: Apache-2.0
"""Stage a pinned SmallThingz/ui codeload archive offline. Python 3.9+, Linux."""
import argparse
import gzip
import hashlib
import io
import json
import os
from pathlib import Path
import re
import stat
import tarfile
import tempfile

MIB = 1024 * 1024
STAGE_HELPER = Path("scripts/stage_ui.py")
CACHE_PREFIX = r"[a-z0-9][a-z0-9-]{0,30}-"


def require(ok, message):
    if not ok:
        raise ValueError(message)


def bounded(stream, limit):
    data = stream.read(limit + 1)
    require(len(data) <= limit, "UI input exceeds size limit")
    return data


def valid_parts(parts):
    return (len(parts) <= 32
            and all(re.fullmatch(r"[a-zA-Z0-9_.@+ -]{1,160}", p)
                    and p not in (".", "..", ".git") for p in parts))


def snapshot(data, commit, wanted=None):
    """Validate all archive metadata; read only wanted regular files if requested."""
    require(re.fullmatch(r"[a-f0-9]{40}", commit), "full UI commit required")
    require(len(data) <= 32 * MIB, "UI input exceeds size limit")
    # Bound expanded metadata too, including PAX and GNU long names.
    with gzip.GzipFile(fileobj=io.BytesIO(data)) as gz:
        raw = bounded(gz, 64 * MIB)
    files = {}
    seen = set()
    paths = set()
    regular = set()
    with tarfile.open(fileobj=io.BytesIO(raw), mode="r:") as tar:
        for item in tar:
            parts = item.name.split("/")
            require(len(seen) < 4096 and len(item.name) <= 512
                    and parts[0] == "ui-" + commit and item.name not in seen
                    and valid_parts(parts), "invalid or duplicate UI path or revision")
            seen.add(item.name)
            path = Path(*parts[1:])
            paths.add(path)
            if item.isdir():
                require(item.size == 0, "invalid directory")
                continue
            require(len(parts) > 1 and item.type in (tarfile.REGTYPE, tarfile.AREGTYPE)
                    and item.sparse is None and 0 <= item.size <= 16 * MIB,
                    "expected regular UI file")
            regular.add(path)
            if wanted is not None and path == STAGE_HELPER:
                require(item.size <= 128 * 1024, "UI archive helper exceeds size limit")
            if wanted is None or path in wanted:
                with tar.extractfile(item) as stream:
                    content = stream.read()
                require(len(content) == item.size, "invalid regular UI size")
                files[path] = content
    require(regular, "empty UI source")
    require(not any(d in regular for p in paths for d in p.parents), "conflicting paths")
    require(wanted is None or set(files) == set(wanted), "missing selected UI file")
    return files


def verify(root, files, exact_mode=None):
    dirs = {d for path in files for d in path.parents}
    pending = [Path(".")]
    found = 0
    while pending:
        directory = pending.pop()
        for entry in (root / directory).iterdir():
            key = directory / entry.name
            info = entry.lstat()
            if key in dirs and stat.S_ISDIR(info.st_mode):
                pending.append(key)
                continue
            require(key in files and stat.S_ISREG(info.st_mode) and info.st_nlink == 1
                    and (exact_mode is None or stat.S_IMODE(info.st_mode) == exact_mode)
                    and info.st_size == len(files[key]) and entry.read_bytes() == files[key],
                    f"unexpected or changed UI input {entry}")
            found += 1
    require(found == len(files), "incomplete UI cache")


def stage(lock, archive, cache):
    with lock.open("rb") as stream:
        match = re.fullmatch(rb"_ui_commit=([a-f0-9]{40})\n_ui_sha256=([a-f0-9]{64})\n?",
                             bounded(stream, 128))
    require(match, "expected _ui_commit and _ui_sha256 in ui.lock")
    commit, digest = (field.decode() for field in match.groups())
    archive = archive or lock.with_name(f"smallthingz-ui-{commit}.tar.gz")
    with archive.open("rb") as stream:
        data = bounded(stream, 32 * MIB)
    require(hashlib.sha256(data).hexdigest() == digest, "UI SHA-256 mismatch")
    files = snapshot(data, commit)

    return materialize(cache, digest, files)


def materialize(cache, identity, files, exact_mode=None):
    # Private build directory, no concurrent untrusted writers.
    require(re.fullmatch(rf"(?:{CACHE_PREFIX})?[a-f0-9]{{64}}", identity),
            "invalid UI cache identity")
    cache = Path(cache).absolute()
    for directory in [*reversed(cache.parents), cache]:
        require(directory.name != ".." and not directory.is_symlink(), "unsafe cache path")
    cache.mkdir(parents=True, exist_ok=True)
    root = cache / identity
    require(not root.is_symlink(), "unsafe UI destination")
    if not root.exists():
        with tempfile.TemporaryDirectory(dir=cache) as tmp:
            tree = Path(tmp) / "source"
            for name, content in files.items():
                target = tree / name
                target.parent.mkdir(parents=True, exist_ok=True)
                if exact_mode is None:
                    target.write_bytes(content)
                else:
                    # Selected sources are data, not executable archive
                    # payloads. Normalize independently of tar mode and umask.
                    with target.open("xb") as stream:
                        stream.write(content)
                        os.fchmod(stream.fileno(), exact_mode)
            try:
                tree.rename(root)
            except OSError:
                if not root.is_dir():
                    raise
    require(root.is_dir() and not root.is_symlink(), "unsafe UI destination")
    verify(root, files, exact_mode)
    return root


def sha(data):
    return hashlib.sha256(data).hexdigest()


def read_selection(data, digest):
    """The independently pinned manifest is the consumer's exact allowlist."""
    require(len(data) <= 8192 and re.fullmatch(r"[a-f0-9]{64}", digest)
            and sha(data) == digest, "UI selection SHA-256 mismatch")
    require(data.endswith(b"\n"), "expected LF UI selection")
    selected = {}
    names = []
    for row in data.decode("ascii").split("\n")[:-1]:
        match = re.fullmatch(r"([a-f0-9]{64})  (.+)", row)
        require(match is not None, "invalid UI selection row")
        checksum, name = match.groups()
        path = Path(name)
        require(len(name) + 44 <= 512 and valid_parts(["ui-" + "0" * 40] + name.split("/"))
                and name == str(path) and path not in selected and path != STAGE_HELPER,
                "invalid or duplicate UI selection path")
        names.append(name)
        selected[path] = checksum
    require(selected and names == sorted(names), "expected nonempty sorted UI selection")
    return selected


def selection_identity(files, archive_digest, selection, policy, namespace, cache_prefix=""):
    if policy == "content-json-v1":
        require(not namespace and not cache_prefix, "content cache does not use a namespace or prefix")
        # Preserve the existing MyTed content-manifest key and warm cache.
        manifest = {str(p): sha(data) for p, data in files.items()}
        return sha(json.dumps(manifest, sort_keys=True).encode())
    require(isinstance(namespace, str) and re.fullmatch(r"[a-z0-9][a-z0-9-]{0,63}", namespace),
            "invalid UI cache namespace")
    if policy == "archive-manifest-v1":
        require(not cache_prefix, "archive cache does not use a prefix")
        return sha(namespace.encode("ascii") + b"\0" + archive_digest.encode("ascii")
                   + b"\0" + selection)
    require(policy == "content-framed-v1" and isinstance(cache_prefix, str)
            and (not cache_prefix or re.fullmatch(CACHE_PREFIX, cache_prefix)),
            "invalid UI cache policy or prefix")
    # Preserve length-framed MyVid content keys without requiring a second
    # extraction or any app-specific code in the common stager.
    digest = hashlib.sha256(namespace.encode("ascii") + b"\0")
    for path, content in sorted(files.items(), key=lambda item: item[0].as_posix()):
        name = path.as_posix().encode("ascii")
        digest.update(len(name).to_bytes(4, "big"))
        digest.update(name)
        digest.update(len(content).to_bytes(8, "big"))
        digest.update(content)
    return cache_prefix + digest.hexdigest()


def stage_verified_selection(data, commit, digest, selection, selection_digest,
                             helper_digest, cache, policy, namespace="", cache_prefix=""):
    """Stage exact app-selected source using the separately verified raw helper.

    The caller checks the pinned helper and archive before executing this code.
    Verify both source identities again here; the archive's helper member is
    compared as inert bytes, never loaded or materialized.
    """
    require(re.fullmatch(r"[a-f0-9]{64}", digest) and len(data) <= 32 * MIB
            and sha(data) == digest, "UI SHA-256 mismatch")
    require(re.fullmatch(r"[a-f0-9]{64}", helper_digest), "invalid UI helper digest")
    selected = read_selection(selection, selection_digest)
    files = snapshot(data, commit, set(selected) | {STAGE_HELPER})
    helper = files.pop(STAGE_HELPER)
    require(len(helper) <= 128 * 1024 and sha(helper) == helper_digest,
            "UI archive helper mismatch")
    require(all(sha(content) == selected[path] for path, content in files.items()),
            "selected UI file hash mismatch")
    identity = selection_identity(files, digest, selection, policy, namespace, cache_prefix)
    return materialize(cache, identity, files, exact_mode=0o644)


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--lock", type=Path, default=Path("ui.lock"))
    parser.add_argument("--archive", type=Path, default=os.getenv("SMALLTHINGZ_UI_ARCHIVE"))
    parser.add_argument("--cache", type=Path, default=Path("build/smallthingz"))
    args = parser.parse_args()
    try:
        print(stage(args.lock, args.archive, args.cache))
    except (OSError, ValueError, EOFError, tarfile.TarError) as exc:
        parser.error(str(exc))
