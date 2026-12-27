import gzip
import hashlib
import io
import json
import os
from pathlib import Path
import tarfile
import tempfile
import unittest

from stage_ui import MIB, STAGE_HELPER, read_selection, sha, snapshot, stage, stage_verified_selection
from stage_ui_bootstrap import run as bootstrap


class StageTest(unittest.TestCase):
    def setUp(self):
        tmp = tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        self.base = Path(tmp.name)
        self.lock = self.base / "ui.lock"
        self.cache = self.base / "cache"
        self.rev = "a" * 40
        self.archive = self.base / f"smallthingz-ui-{self.rev}.tar.gz"
        self.prefix = f"ui-{self.rev}/"
        self.make()

    def make(self, extra=None, kind=tarfile.REGTYPE):
        with tarfile.open(self.archive, "w:gz") as out:
            entry = tarfile.TarInfo(self.prefix + "qt/file")
            entry.size = 2
            out.addfile(entry, io.BytesIO(b"ok"))
            if extra:
                entry = tarfile.TarInfo(extra)
                entry.type = kind
                entry.linkname = "../../outside"
                out.addfile(entry)
        digest = hashlib.sha256(self.archive.read_bytes()).hexdigest()
        self.lock.write_text(f"_ui_commit={self.rev}\n_ui_sha256={digest}\n")

    def prepare(self):
        return stage(self.lock, None, self.cache)

    def test_offline_and_warm(self):
        root = self.prepare()
        self.assertEqual((root / "qt/file").read_bytes(), b"ok")

        def stats():
            return {p: (p.stat().st_ino, p.stat().st_mtime_ns)
                    for p in self.cache.rglob("*")}

        before = stats()
        self.assertEqual(root, self.prepare())
        self.assertEqual(before, stats())

    def test_legacy_stage_retains_umask_mode(self):
        old_umask = os.umask(0o077)
        try:
            root = self.prepare()
        finally:
            os.umask(old_umask)
        self.assertEqual((root / "qt/file").stat().st_mode & 0o777, 0o600)
        # The original whole-tree stager does not normalize or reject
        # regular source permission bits.
        self.assertEqual(self.prepare(), root)

    def test_bad_hash_even_warm(self):
        self.prepare()
        self.archive.write_bytes(b"wrong")
        with self.assertRaisesRegex(ValueError, "SHA-256"):
            self.prepare()

    def test_paths(self):
        for name in ("/absolute", "ui-other/file", self.prefix + "../outside",
                     self.prefix + "qt/file", self.prefix + "x" * 161,
                     self.prefix + "x/" * 33 + "file"):
            with self.subTest(name=name), self.assertRaises(ValueError):
                self.make(name)
                self.prepare()
        self.assertFalse(self.cache.exists())

    def test_links_and_fifo(self):
        for kind in (tarfile.SYMTYPE, tarfile.LNKTYPE, tarfile.FIFOTYPE):
            with self.subTest(kind=kind), self.assertRaises(ValueError):
                self.make(self.prefix + "link", kind)
                self.prepare()
        self.assertFalse(self.cache.exists())

    def test_cache_links(self):
        self.cache.symlink_to(self.base)
        with self.assertRaises(ValueError):
            self.prepare()
        self.cache.unlink()
        root = self.prepare()
        (root / "qt").rename(self.base / "outside")
        (root / "qt").symlink_to(self.base / "outside")
        with self.assertRaises(ValueError):
            self.prepare()

    def test_cache_drift(self):
        (self.prepare() / "qt/file").write_bytes(b"no")
        with self.assertRaises(ValueError):
            self.prepare()


class SelectiveStageTest(unittest.TestCase):
    def setUp(self):
        tmp = tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        self.base = Path(tmp.name)
        self.lock = self.base / "ui.lock"
        self.stage_lock = self.base / "ui.stage.lock"
        self.selection = self.base / "ui.sources.sha256"
        self.cache = self.base / "cache"
        self.commit = "b" * 40
        self.archive = self.base / f"smallthingz-ui-{self.commit}.tar.gz"
        self.prefix = f"ui-{self.commit}/"
        self.helper = Path(__file__).with_name("stage_ui.py").read_bytes()
        self.helper_digest = sha(self.helper)
        self.helper_file = self.base / f"smallthingz-stage-{self.helper_digest}.py"
        self.helper_file.write_bytes(self.helper)
        self.selected = {"qt/include/a.hpp": b"abc", "qt/licenses/MIT": b"license"}
        self.manifest = "".join(sha(b) + "  " + p + "\n" for p, b in sorted(self.selected.items())).encode()
        self.write_selection(self.manifest)
        self.make()

    def write_selection(self, manifest, helper_digest=None):
        self.selection.write_bytes(manifest)
        self.stage_lock.write_text(f"_ui_helper_sha256={helper_digest or self.helper_digest}\n"
                                   f"_ui_selection_sha256={sha(manifest)}\n")

    def make(self, extra=(), archive_helper=None, include_helper=True):
        # extra entries are (literal name, bytes, tar type) and may be malformed.
        entries = [(self.prefix + p, b, tarfile.REGTYPE) for p, b in self.selected.items()]
        if include_helper:
            entries.append((self.prefix + str(STAGE_HELPER),
                            self.helper if archive_helper is None else archive_helper, tarfile.REGTYPE))
        entries.append((self.prefix + "unrelated/large.cpp", b"not a selected source", tarfile.REGTYPE))
        with tarfile.open(self.archive, "w:gz") as out:
            for name, data, kind in entries + list(extra):
                item = tarfile.TarInfo(name)
                item.type = kind
                if kind == tarfile.REGTYPE:
                    item.size = len(data)
                    out.addfile(item, io.BytesIO(data))
                else:
                    item.linkname = "../../outside"
                    out.addfile(item)
        self.data = self.archive.read_bytes()
        self.digest = sha(self.data)
        self.lock.write_text(f"_ui_commit={self.commit}\n_ui_sha256={self.digest}\n")

    def select(self, manifest=None, digest=None, policy="archive-manifest-v1", namespace="fixture-v1",
               cache_prefix=""):
        manifest = self.manifest if manifest is None else manifest
        return stage_verified_selection(self.data, self.commit, self.digest, manifest,
            sha(manifest) if digest is None else digest, self.helper_digest,
            self.cache, policy, namespace, cache_prefix)

    def boot(self, helper=None, archive=None, policy="archive-manifest-v1", namespace="fixture-v1",
             cache_prefix=""):
        return bootstrap(self.lock, self.stage_lock, self.selection, self.cache,
                         policy, namespace, archive, helper, cache_prefix)

    def test_exact_selection_and_warm_cache(self):
        root = self.select()
        self.assertEqual(root.name, sha(b"fixture-v1\0" + self.digest.encode() + b"\0" + self.manifest))
        self.assertEqual({str(p.relative_to(root)) for p in root.rglob("*") if p.is_file()}, set(self.selected))
        for path, content in self.selected.items():
            self.assertEqual((root / path).read_bytes(), content)
        self.assertFalse((root / STAGE_HELPER).exists())
        self.assertFalse((root / "unrelated").exists())
        def metadata():
            return {p: (p.stat().st_ino, p.stat().st_mtime_ns, p.stat().st_mode)
                    for p in self.cache.rglob("*")}
        before = metadata()
        self.assertEqual(self.boot(), root)
        self.assertEqual(metadata(), before)

    def test_selective_source_mode_is_exact_independent_of_umask(self):
        old_umask = os.umask(0o077)
        try:
            root = self.select()
        finally:
            os.umask(old_umask)
        for path in self.selected:
            self.assertEqual((root / path).stat().st_mode & 0o7777, 0o644)
        before = {p: ((root / p).stat().st_ino, (root / p).stat().st_mtime_ns)
                  for p in self.selected}
        self.assertEqual(self.boot(), root)
        self.assertEqual(before, {p: ((root / p).stat().st_ino, (root / p).stat().st_mtime_ns)
                                  for p in self.selected})

    def test_content_policy_preserves_old_key_and_reuses_across_unrelated_archive_change(self):
        root = self.select(policy="content-json-v1", namespace="")
        previous = root.stat().st_ino
        expected = sha(json.dumps({p: sha(b) for p, b in self.selected.items()}, sort_keys=True).encode())
        self.assertEqual(root.name, expected)
        old_digest = self.digest
        self.make([(self.prefix + "unrelated/new.hpp", b"new", tarfile.REGTYPE)])
        self.assertNotEqual(old_digest, self.digest)
        self.assertEqual(root, self.select(policy="content-json-v1", namespace=""))
        self.assertEqual(root.stat().st_ino, previous)
        with self.assertRaises(ValueError):
            self.select(policy="content-json-v1", namespace="unexpected")

    def test_content_framed_policy_retains_length_framed_legacy_key(self):
        domain = "smallthingz-myvid-ui-header-closure-v1"
        prefix = "myvid-"
        digest = hashlib.sha256(b"smallthingz-myvid-ui-header-closure-v1\0")
        for path, content in sorted(self.selected.items()):
            name = path.encode("ascii")
            digest.update(len(name).to_bytes(4, "big"))
            digest.update(name)
            digest.update(len(content).to_bytes(8, "big"))
            digest.update(content)
        expected = prefix + digest.hexdigest()
        root = self.select(policy="content-framed-v1", namespace=domain, cache_prefix=prefix)
        self.assertEqual(root.name, expected)
        before = {p: (p.stat().st_ino, p.stat().st_mtime_ns) for p in root.rglob("*")}
        self.make([(self.prefix + "unrelated/new.hpp", b"changed", tarfile.REGTYPE)])
        self.assertEqual(self.boot(policy="content-framed-v1", namespace=domain, cache_prefix=prefix), root)
        self.assertEqual({p: (p.stat().st_ino, p.stat().st_mtime_ns) for p in root.rglob("*")}, before)

    def test_bootstrap_retains_original_helper_call_signature(self):
        # Model the original verified helper signature without
        # vendoring another copy of the shared parser.
        helper = ("def stage_verified_selection(data, commit, digest, manifest, "
                  "selection_digest, helper_digest, cache, policy, namespace):\n"
                  "    return cache / (policy + '-' + namespace)\n").encode()
        raw_helper = self.base / "old-api-helper.py"
        raw_helper.write_bytes(helper)
        self.write_selection(self.manifest, sha(helper))
        self.make(archive_helper=helper)
        root = self.boot(helper=raw_helper)
        self.assertEqual(root, self.cache / "archive-manifest-v1-fixture-v1")
        self.assertFalse(self.cache.exists())

    def test_content_framed_policy_rejects_unsafe_domain_and_prefix(self):
        for namespace in ("", "../domain", "dot.name", "UPPER", "a"*65, "under_score"):
            with self.subTest(namespace=namespace), self.assertRaises(ValueError):
                self.select(policy="content-framed-v1", namespace=namespace, cache_prefix="valid-")
        for prefix in ("../outside-", "/absolute-", "missingdash", "-leading-", "a"*32+"-", "under_score-"):
            with self.subTest(prefix=prefix), self.assertRaises(ValueError):
                self.select(policy="content-framed-v1", namespace="valid", cache_prefix=prefix)
        with self.assertRaises(ValueError):
            self.select(policy="content-json-v1", namespace="", cache_prefix="other-")
        with self.assertRaises(ValueError):
            self.select(policy="archive-manifest-v1", namespace="valid", cache_prefix="other-")
        self.assertFalse(self.cache.exists())
        # Accept the documented bounded 64-character domain and 32-character prefix.
        root = self.select(policy="content-framed-v1", namespace="a"*64, cache_prefix="b"*31+"-")
        self.assertTrue(root.name.startswith("b"*31+"-"))
        self.assertEqual(len(root.name), 96)

    def test_manifest_format_and_independent_digest(self):
        good = self.manifest
        variations = [
            b"", good.rstrip(b"\n"), good + good, good[::-1],
            b"0" * 64 + b"  ../unsafe\n",
            b"0" * 64 + b"  /absolute\n",
            b"0" * 64 + b"  qt//file\n",
            b"0" * 64 + b"  scripts/stage_ui.py\n",
            b"0" * 64 + b"  qt/.git/file\n",
            b"0" * 64 + b"  qt/" + b"x"*161 + b"\n",
            b"0" * 64 + b"  " + b"x/"*32 + b"file\n",
            b"0" * 64 + b"  qt/" + b"\xff\n",
            b"\n" * 8193,
            b"\n".join(reversed(good.splitlines())) + b"\n",
        ]
        for manifest in variations:
            with self.subTest(manifest=manifest[:100]), self.assertRaises(ValueError):
                read_selection(manifest, sha(manifest))
        with self.assertRaisesRegex(ValueError, "selection SHA"):
            self.select(good, "0"*64)
        with self.assertRaisesRegex(ValueError, "selection SHA"):
            self.select(good + b"0"*64+b"  qt/extra\n", sha(good))
        self.assertFalse(self.cache.exists())

    def test_manifest_missing_file_and_wrong_member_digest(self):
        with self.assertRaisesRegex(ValueError, "missing selected"):
            self.select(b"0"*64 + b"  qt/missing.hpp\n")
        with self.assertRaisesRegex(ValueError, "selected UI file hash"):
            self.select(b"0"*64 + b"  qt/include/a.hpp\n")
        self.assertFalse(self.cache.exists())

    def test_unselected_malformed_metadata_is_not_ignored(self):
        variations = [
            ("/absolute", b"", tarfile.REGTYPE),
            ("ui-wrong/file", b"", tarfile.REGTYPE),
            (self.prefix + "../outside", b"", tarfile.REGTYPE),
            (self.prefix + "unrelated/large.cpp", b"", tarfile.REGTYPE),
            (self.prefix + "unrelated/link", b"", tarfile.SYMTYPE),
            (self.prefix + "unrelated/link", b"", tarfile.LNKTYPE),
            (self.prefix + "unrelated/pipe", b"", tarfile.FIFOTYPE),
            (self.prefix + "qt/include/a.hpp/dir", b"", tarfile.DIRTYPE),
            (self.prefix + "qt/include/a.hpp/child", b"", tarfile.REGTYPE),
            (self.prefix + "unrelated/" + "a"*161, b"", tarfile.REGTYPE),
            (self.prefix + "x/"*33 + "file", b"", tarfile.REGTYPE),
        ]
        for extra in variations:
            with self.subTest(extra=extra), self.assertRaises(ValueError):
                self.make([extra])
                self.select()
        self.assertFalse(self.cache.exists())

    def test_archive_helper_is_never_executed_or_materialized(self):
        sentinel = self.base / "archive-code-ran"
        malicious = ("from pathlib import Path\nPath(" + repr(str(sentinel)) + ").touch()\n").encode()
        self.make(archive_helper=malicious)
        with self.assertRaisesRegex(ValueError, "archive helper mismatch"):
            self.boot()
        self.assertFalse(sentinel.exists())
        self.assertFalse(self.cache.exists())
        self.make(include_helper=False)
        with self.assertRaisesRegex(ValueError, "missing selected"):
            self.select()
        self.make(archive_helper=b"x"*(128*1024+1))
        with self.assertRaisesRegex(ValueError, "helper exceeds"):
            self.select()
        self.assertFalse(self.cache.exists())

    def test_bootstrap_does_not_execute_unverified_source(self):
        sentinel = self.base / "helper-code-ran"
        malicious = ("from pathlib import Path\nPath(" + repr(str(sentinel)) + ").touch()\n").encode()
        helper_file = self.base / "malicious.py"
        helper_file.write_bytes(malicious)
        with self.assertRaisesRegex(ValueError, "helper SHA"):
            self.boot(helper=helper_file)
        self.assertFalse(sentinel.exists())
        # Even a helper whose SHA matches the explicit pin never runs before
        # the archive's independently pinned hash and selection are verified.
        self.write_selection(self.manifest, sha(malicious))
        self.archive.write_bytes(b"archive corruption")
        with self.assertRaisesRegex(ValueError, "UI SHA"):
            self.boot(helper=helper_file)
        self.assertFalse(sentinel.exists())
        self.make()
        self.selection.write_bytes(b"manifest corruption")
        with self.assertRaisesRegex(ValueError, "selection SHA"):
            self.boot(helper=helper_file)
        self.assertFalse(sentinel.exists())
        self.assertFalse(self.cache.exists())

    def test_only_verified_normal_source_symlinks_allowed(self):
        archive_link = self.base / "makepkg-archive"
        archive_link.symlink_to(self.archive)
        helper_link = self.base / "makepkg-helper"
        helper_link.symlink_to(self.helper_file)
        self.assertEqual(self.boot(helper=helper_link, archive=archive_link), self.select())
        other_lock = self.base / "ui.real.lock"
        self.lock.rename(other_lock)
        self.lock.symlink_to(other_lock)
        with self.assertRaises(OSError):
            self.boot()

    def test_cache_byte_mode_path_and_link_integrity(self):
        root = self.select()
        target = root / "qt/include/a.hpp"
        outside = self.base / "outside.hpp"
        outside.write_bytes(b"abc")
        target.unlink()
        target.symlink_to(outside)
        with self.assertRaisesRegex(ValueError, "changed UI input"):
            self.select()
        target.unlink()
        os.link(outside, target)
        with self.assertRaisesRegex(ValueError, "changed UI input"):
            self.select()
        target.unlink()
        target.write_bytes(b"abc")
        for mode in (0o4644, 0o0600, 0o0755):
            target.chmod(mode)
            with self.subTest(mode=mode), self.assertRaisesRegex(ValueError, "changed UI input"):
                self.select()
            self.assertEqual(target.stat().st_mode & 0o7777, mode)
        target.chmod(0o644)
        target.write_bytes(b"xyz")
        with self.assertRaisesRegex(ValueError, "changed UI input"):
            self.select()
        target.write_bytes(b"abc")
        (root / "unexpected").write_bytes(b"x")
        with self.assertRaisesRegex(ValueError, "changed UI input"):
            self.select()
        self.assertEqual(outside.read_bytes(), b"abc")

    def test_bounded_archive_metadata_and_expansion(self):
        # Tar metadata is rejected before reading an oversized regular member.
        oversized = tarfile.TarInfo(self.prefix + "unrelated/oversized")
        oversized.size = 16*MIB + 1
        with self.assertRaisesRegex(ValueError, "expected regular UI file"):
            snapshot(gzip.compress(oversized.tobuf()), self.commit, set())
        # Bound the decompressed stream even before parsing archive metadata.
        gz = io.BytesIO()
        with gzip.GzipFile(fileobj=gz, mode="wb") as out:
            block = b"0"*MIB
            for _ in range(64):
                out.write(block)
            out.write(b"0")
        with self.assertRaisesRegex(ValueError, "size limit"):
            snapshot(gz.getvalue(), self.commit, set())
        self.assertFalse(self.cache.exists())

    def test_truncated_unselected_regular_member_is_rejected(self):
        # The selective parser must not silently admit a truncated payload
        # just because its member is outside the consumer's allowlist.
        raw = bytearray()
        for path, content in self.selected.items():
            item = tarfile.TarInfo(self.prefix + path)
            item.size = len(content)
            raw.extend(item.tobuf())
            raw.extend(content)
            raw.extend(b"\0" * ((-len(content)) % 512))
        tail = tarfile.TarInfo(self.prefix + "unrelated/truncated")
        tail.size = 512
        raw.extend(tail.tobuf())
        with self.assertRaises((ValueError, tarfile.TarError)):
            snapshot(gzip.compress(raw), self.commit, {Path(p) for p in self.selected})

    def test_bootstrap_checks_regular_kind_and_bounds_before_execution(self):
        pipe = self.base / "pipe"
        os.mkfifo(pipe)
        with self.assertRaisesRegex(ValueError, "regular UI input"):
            self.boot(helper=pipe)
        oversized = self.base / "too-large.py"
        with oversized.open("wb") as output:
            output.seek(128*1024)
            output.write(b"x")
        with self.assertRaisesRegex(ValueError, "size limit"):
            self.boot(helper=oversized)
        with self.assertRaisesRegex(ValueError, "size limit"):
            snapshot(b"x"*(32*MIB+1), self.commit, set())
        self.assertFalse(self.cache.exists())

    def test_archive_header_count_limit_applies_to_unselected_members(self):
        extras = [(self.prefix + "extras/" + str(n), b"", tarfile.REGTYPE) for n in range(4096)]
        self.make(extras)
        with self.assertRaisesRegex(ValueError, "invalid or duplicate UI path"):
            self.select()
        self.assertFalse(self.cache.exists())


if __name__ == "__main__":
    unittest.main()
