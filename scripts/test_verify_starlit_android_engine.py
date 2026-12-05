"""Regression tests for the pinned Android engine and APK checks."""

import hashlib
import importlib.util
from pathlib import Path
import tempfile
import unittest
from zipfile import ZipFile

SPEC = importlib.util.spec_from_file_location(
    "verify_engine", Path(__file__).with_name("verify-starlit-android-engine.py")
)
verify = importlib.util.module_from_spec(SPEC)
SPEC.loader.exec_module(verify)


class VerifyStarlitAndroidEngineTest(unittest.TestCase):
    def setUp(self):
        self.temp = tempfile.TemporaryDirectory()
        self.addCleanup(self.temp.cleanup)
        self.root = Path(self.temp.name)
        self.pin = self.root / "pin.properties"
        self.pin.write_text("revision=" + "a" * 40 + "\nversion=0.1.7\n")
        self.aar = self.root / "starlit-engine.aar"
        self.create_aar()

    def create_aar(self, abis=verify.ABIS):
        with ZipFile(self.aar, "w") as archive:
            archive.writestr("classes.jar", b"wrapper")
            for abi in abis:
                archive.writestr(f"jni/{abi}/{verify.LIBRARY}", abi.encode())
        self.refresh_manifest()

    def refresh_manifest(self):
        digest = hashlib.sha256(self.aar.read_bytes()).hexdigest()
        (self.root / "manifest.properties").write_text(
            self.pin.read_text() + f"sha256={digest}\n"
        )

    def engine(self):
        return verify.verify_engine(self.pin, self.root)

    def apk(self, engine_bytes=b"arm64-v8a", extra_abi=None):
        path = self.root / "app.apk"
        with ZipFile(path, "w") as archive:
            archive.writestr(f"lib/arm64-v8a/{verify.LIBRARY}", engine_bytes)
            if extra_abi:
                archive.writestr(f"lib/{extra_abi}/libother.so", b"other")
        return path

    def test_exact_engine_is_accepted(self):
        verify.verify_apk(self.apk(), self.engine())

    def test_mismatched_pin_is_rejected(self):
        self.pin.write_text("revision=" + "b" * 40 + "\nversion=0.1.7\n")
        with self.assertRaisesRegex(ValueError, "provenance"):
            self.engine()

    def test_changed_aar_is_rejected(self):
        with self.aar.open("ab") as archive:
            archive.write(b"modified")
        with self.assertRaisesRegex(ValueError, "SHA-256"):
            self.engine()

    def test_missing_abi_is_rejected_even_with_fresh_checksum(self):
        self.create_aar(verify.ABIS - {"x86"})
        with self.assertRaisesRegex(ValueError, "exactly four"):
            self.engine()

    def test_wrong_native_payload_is_rejected(self):
        with self.assertRaisesRegex(ValueError, "differs"):
            verify.verify_apk(self.apk(b"old engine"), self.engine())

    def test_apk_missing_engine_for_other_native_abi_is_rejected(self):
        with self.assertRaisesRegex(ValueError, "missing engine"):
            verify.verify_apk(self.apk(extra_abi="x86"), self.engine())


if __name__ == "__main__":
    unittest.main()
