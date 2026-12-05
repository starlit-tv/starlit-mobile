"""Synthetic fixtures only: validate publication inputs without a live release."""
import hashlib
from pathlib import Path
import tempfile
import unittest

from publish_verified_android import (
    ABIS, SIGNER, WORKFLOW, release_version, verify_manifest, verify_release, verify_run,
)


class PublicationTests(unittest.TestCase):
    def setUp(self):
        self.temp = tempfile.TemporaryDirectory()
        self.addCleanup(self.temp.cleanup)
        self.directory = Path(self.temp.name)
        self.manifest = {}
        for abi in ABIS:
            name = f"Starlit-Android-{abi}-2.0.0.apk"
            content = f"synthetic {abi}".encode()
            (self.directory / name).write_bytes(content)
            self.manifest[name] = hashlib.sha256(content).hexdigest()
        self.write_manifest()
        (self.directory / "SOURCE-COMMIT.txt").write_text("a" * 40)
        (self.directory / "RELEASE-NOTES.md").write_text("Synthetic release")

    def write_manifest(self):
        (self.directory / "SHA256SUMS.txt").write_text(
            "".join(f"{digest}  {name}\n" for name, digest in self.manifest.items())
        )

    def test_version(self):
        self.assertEqual(release_version("v2.0.0"), ("2.0.0", 20000))
        for tag in ("v1.34.0", "v2x0x0", "v2.01.0", "v2.100.0", "v2.0.0-rc1"):
            with self.subTest(tag=tag), self.assertRaises(ValueError):
                release_version(tag)

    def test_manifest(self):
        self.assertEqual(verify_manifest(self.directory, "2.0.0"), self.manifest)
        (self.directory / next(iter(self.manifest))).write_bytes(b"tampered")
        with self.assertRaisesRegex(ValueError, "Checksum mismatch"):
            verify_manifest(self.directory, "2.0.0")

    def test_unexpected_and_missing_files(self):
        unexpected = self.directory / "unexpected.txt"
        unexpected.write_text("extra")
        with self.assertRaisesRegex(ValueError, "Unexpected"):
            verify_manifest(self.directory, "2.0.0")
        unexpected.unlink()
        del self.manifest[next(iter(self.manifest))]
        self.write_manifest()
        with self.assertRaisesRegex(ValueError, "Incomplete"):
            verify_manifest(self.directory, "2.0.0")

    def test_workflow_provenance(self):
        run = dict(head_sha="a" * 40, head_branch="Dev", event="workflow_dispatch",
                   path=WORKFLOW, status="completed", conclusion="success",
                   repository={"full_name": SIGNER})
        verify_run(run, "a" * 40)
        for key, value in (("head_sha", "b" * 40), ("conclusion", "failure"),
                           ("path", ".github/workflows/other.yml"), ("head_branch", "feature")):
            with self.subTest(key=key), self.assertRaises(ValueError):
                verify_run(dict(run, **{key: value}), "a" * 40)

    def test_uploaded_assets_must_match(self):
        hashes = dict(self.manifest)
        hashes["SHA256SUMS.txt"] = hashlib.sha256((self.directory / "SHA256SUMS.txt").read_bytes()).hexdigest()
        assets = [dict(name=name, state="uploaded", digest="sha256:" + digest,
                       size=(self.directory / name).stat().st_size) for name, digest in hashes.items()]
        release = {"draft": True, "assets": assets}
        verify_release(release, self.directory, self.manifest, True)
        assets[0]["digest"] = "sha256:" + "0" * 64
        with self.assertRaisesRegex(ValueError, "digest mismatch"):
            verify_release(release, self.directory, self.manifest, True)


if __name__ == "__main__":
    unittest.main()
