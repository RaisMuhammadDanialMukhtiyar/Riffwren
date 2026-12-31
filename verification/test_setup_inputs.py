"""Offline regression tests for the input installer. Run with python verification/test_setup_inputs.py."""
import hashlib
from pathlib import Path
from tempfile import TemporaryDirectory
import unittest
from unittest.mock import patch
from zipfile import ZipFile

import setup_inputs as setup


class RestoreTests(unittest.TestCase):
    def setUp(self):
        tmp = TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        self.folder = Path(tmp.name)
        self.root = self.folder / "checkout"
        self.root.mkdir()
        self.archive = self.folder / "local copy.zip"
        self.items = {"engines/libvlc-x86.aar": b"engine", "dependencies/runtime/lib.jar": b"runtime"}
        self.pins = {name: hashlib.sha256(data).hexdigest() for name, data in self.items.items()}
        with ZipFile(self.archive, "w") as z:
            for name, data in self.items.items():
                z.writestr("Riffwren/" + name, data)
            z.writestr("Riffwren/README.md", "must stay out")
            z.writestr("Riffwren/../../outside", "must stay out")
        trusted = hashlib.sha256(self.archive.read_bytes()).hexdigest()
        override = patch.object(setup, "ARCHIVE_SHA256", trusted)
        override.start()
        self.addCleanup(override.stop)

    def install(self):
        return setup.restore(self.root, self.archive, self.pins)

    def test_only_selected_files_are_restored_and_reruns_are_safe(self):
        self.assertEqual(self.install(), 2)
        self.assertFalse((self.folder / "outside").exists())
        self.assertFalse((self.root / "README.md").exists())
        self.assertEqual(setup.missing_inputs(self.root, self.pins), [])
        self.assertEqual(self.install(), 0)

    def test_wrong_zip_rejected_before_extraction(self):
        with self.archive.open("ab") as output:
            output.write(b"unexpected change")
        with self.assertRaisesRegex(ValueError, "Wrong SHA-256"):
            self.install()
        self.assertFalse(list(self.root.iterdir()))

    def test_bad_member_does_not_leave_partial_setup(self):
        self.pins["dependencies/runtime/lib.jar"] = "0" * 64
        with self.assertRaisesRegex(ValueError, "Unexpected SHA-256"):
            self.install()
        self.assertFalse(list(self.root.iterdir()))

    def test_does_not_overwrite_local_edits(self):
        path = self.root / "dependencies/runtime/lib.jar"
        path.parent.mkdir(parents=True)
        path.write_bytes(b"working copy")
        with self.assertRaisesRegex(ValueError, "Modified file"):
            self.install()
        self.assertEqual(path.read_bytes(), b"working copy")
        self.assertFalse((self.root / "engines").exists())

    def test_rejects_linked_parent(self):
        try:
            (self.root / "engines").symlink_to(self.folder, target_is_directory=True)
        except (OSError, NotImplementedError):
            self.skipTest("Creating symlinks is unavailable")
        with self.assertRaisesRegex(ValueError, "linked path"):
            self.install()
        self.assertFalse((self.folder / "libvlc-x86.aar").exists())


if __name__ == "__main__":
    unittest.main()
