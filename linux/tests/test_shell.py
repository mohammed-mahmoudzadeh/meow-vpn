import sys
import tempfile
import unittest
from pathlib import Path
from unittest import mock

sys.path.insert(0, str(Path(__file__).resolve().parent.parent))

from meow_vpn_forward import shell


class ShellTest(unittest.TestCase):
    def test_enable_then_disable_restores_files(self):
        with tempfile.TemporaryDirectory() as folder:
            root = Path(folder)
            rc = root / "bashrc"
            rc.write_text("alias a=b\n")
            with mock.patch.multiple(shell, PROFILE=root / "p.sh", FISH=root / "f.fish", RC_FILES=(rc,)):
                shell.enable()
                shell.enable()
                self.assertEqual(rc.read_text().count(shell.BEGIN), 1)
                self.assertTrue((root / "p.sh").exists())
                shell.disable()
            self.assertEqual(rc.read_text(), "alias a=b\n")
            self.assertFalse((root / "p.sh").exists())


if __name__ == "__main__":
    unittest.main()
