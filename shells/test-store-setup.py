#!/usr/bin/env python3
"""Onboarding wrapper must preserve the bootstrap result and clean its temp file."""
import os, subprocess, tempfile, unittest
from pathlib import Path
SCRIPT = Path(__file__).with_name('store-setup.sh')
class StoreSetup(unittest.TestCase):
    def invoke(self, status):
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            curl = root/'curl'
            curl.write_text('#!/bin/sh\nwhile [ "$#" -gt 0 ]; do\n if [ "$1" = -o ]; then shift; printf "exit %s\\n" "$BOOT_STATUS" > "$1"; exit 0; fi\n shift\ndone\nexit 1\n')
            curl.chmod(0o755)
            r = subprocess.run(['bash', str(SCRIPT), 'join', '--fingerprint', 'fixture', '--tier', 'access'],
                env={**os.environ, 'PATH': str(root)+':'+os.environ['PATH'],
                     'TMPDIR': tmp, 'BOOT_STATUS': str(status)}, text=True, capture_output=True)
            self.assertEqual([p.name for p in root.iterdir()], ['curl'])
            return r
    def test_bootstrap_failure_propagates(self):
        r = self.invoke(23); self.assertEqual(r.returncode, 23, r.stdout+r.stderr)
        self.assertIn('Onboarding incomplete', r.stdout)
    def test_bootstrap_success(self):
        r = self.invoke(0); self.assertEqual(r.returncode, 0, r.stdout+r.stderr)
if __name__ == '__main__': unittest.main()
