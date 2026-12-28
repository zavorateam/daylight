from __future__ import annotations

import sys
import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
sys.path.insert(0, str(ROOT / "tools" / "ci"))

from verify_apk_signature_schemes import required_schemes, verify_output  # noqa: E402


class ApkSignaturePolicyTests(unittest.TestCase):
    V2 = "Verified using v2 scheme (APK Signature Scheme v2): true"
    V3 = "Verified using v3 scheme (APK Signature Scheme v3): true"

    def test_min_sdk_24_requires_v2_but_not_optional_v3(self) -> None:
        self.assertEqual(required_schemes(24), ("v2",))
        self.assertEqual(verify_output(24, self.V2 + "\n"), ("v2",))

    def test_min_sdk_28_requires_v2_and_v3(self) -> None:
        self.assertEqual(required_schemes(28), ("v2", "v3"))
        self.assertEqual(verify_output(28, self.V2 + "\n" + self.V3 + "\n"), ("v2", "v3"))

    def test_rejects_missing_v2_for_every_supported_min_sdk(self) -> None:
        with self.assertRaisesRegex(ValueError, "v2"):
            verify_output(24, self.V3 + "\n")

    def test_rejects_missing_v3_when_min_sdk_can_use_v3(self) -> None:
        with self.assertRaisesRegex(ValueError, "minSdk 28.*v3"):
            verify_output(28, self.V2 + "\n")

    def test_rejects_nonpositive_min_sdk(self) -> None:
        with self.assertRaisesRegex(ValueError, "positive"):
            required_schemes(0)


if __name__ == "__main__":
    unittest.main()
