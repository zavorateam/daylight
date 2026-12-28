from __future__ import annotations

import sys
import os
import shutil
import stat
import subprocess
import tempfile
import unittest
import zipfile
from unittest import mock
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
sys.path.insert(0, str(ROOT / "tools" / "ci"))

from prepare_aab_for_resigning import prepare, validate_entries  # noqa: E402
from verify_aab_signature_coverage import verify as verify_aab_coverage  # noqa: E402


class PrepareAabForResigningTests(unittest.TestCase):
    def test_rejects_encrypted_symlink_and_special_entries(self) -> None:
        encrypted = zipfile.ZipInfo("encrypted")
        encrypted.flag_bits |= 0x1
        with self.assertRaisesRegex(ValueError, "encrypted"):
            validate_entries([encrypted])

        symlink = zipfile.ZipInfo("link")
        symlink.external_attr = (stat.S_IFLNK | 0o777) << 16
        with self.assertRaisesRegex(ValueError, "entry type"):
            validate_entries([symlink])

        device = zipfile.ZipInfo("device")
        device.external_attr = (stat.S_IFCHR | 0o600) << 16
        with self.assertRaisesRegex(ValueError, "entry type"):
            validate_entries([device])

    def test_rejects_entry_count_size_and_compression_ratio_limits(self) -> None:
        import prepare_aab_for_resigning as aab_module

        with mock.patch.object(aab_module, "MAX_ENTRIES", 1):
            with self.assertRaisesRegex(ValueError, "too many"):
                validate_entries([zipfile.ZipInfo("one"), zipfile.ZipInfo("two")])

        oversized = zipfile.ZipInfo("large")
        oversized.file_size = aab_module.MAX_ENTRY_UNCOMPRESSED_BYTES + 1
        with self.assertRaisesRegex(ValueError, "entry exceeds uncompressed"):
            validate_entries([oversized])

        with mock.patch.object(aab_module, "MAX_TOTAL_UNCOMPRESSED_BYTES", 5):
            first = zipfile.ZipInfo("first")
            first.file_size = 3
            first.compress_size = 3
            second = zipfile.ZipInfo("second")
            second.file_size = 3
            second.compress_size = 3
            with self.assertRaisesRegex(ValueError, "total uncompressed"):
                validate_entries([first, second])

        compressed = zipfile.ZipInfo("compressed")
        compressed.file_size = 201
        compressed.compress_size = 1
        with self.assertRaisesRegex(ValueError, "compression ratio"):
            validate_entries([compressed])

    def test_removes_old_jar_signature_and_manifest_but_preserves_payload(self) -> None:
        with tempfile.TemporaryDirectory() as temporary:
            source = Path(temporary) / "input.aab"
            destination = Path(temporary) / "unsigned.aab"
            with zipfile.ZipFile(source, "w") as bundle:
                bundle.writestr("BundleConfig.pb", b"bundle-config")
                bundle.writestr("base/manifest/AndroidManifest.xml", b"manifest")
                bundle.writestr("base/dex/classes.dex", b"dex-payload")
                bundle.writestr("META-INF/MANIFEST.MF", b"Name: base/dex/classes.dex\nSHA-256-Digest: old\n\n")
                bundle.writestr("META-INF/UPLOAD.SF", b"old signature file")
                bundle.writestr("META-INF/UPLOAD.RSA", b"old signature block")
                bundle.writestr("META-INF/OTHER.EC", b"old EC signature")
                bundle.writestr("META-INF/services/example", b"keep metadata")

            prepare(source, destination)

            with zipfile.ZipFile(destination) as result:
                self.assertEqual(
                    set(result.namelist()),
                    {"BundleConfig.pb", "base/manifest/AndroidManifest.xml", "base/dex/classes.dex", "META-INF/services/example"},
                )
                self.assertEqual(result.read("base/dex/classes.dex"), b"dex-payload")
                self.assertEqual(result.read("META-INF/services/example"), b"keep metadata")

    def test_rejects_duplicate_entries(self) -> None:
        with tempfile.TemporaryDirectory() as temporary:
            source = Path(temporary) / "input.aab"
            destination = Path(temporary) / "unsigned.aab"
            with zipfile.ZipFile(source, "w") as bundle:
                bundle.writestr("BundleConfig.pb", b"one")
                bundle.writestr("BundleConfig.pb", b"two")
            with self.assertRaisesRegex(ValueError, "duplicate"):
                prepare(source, destination)

    def test_rejects_path_traversal(self) -> None:
        with tempfile.TemporaryDirectory() as temporary:
            source = Path(temporary) / "input.aab"
            destination = Path(temporary) / "unsigned.aab"
            with zipfile.ZipFile(source, "w") as bundle:
                bundle.writestr("BundleConfig.pb", b"bundle-config")
                bundle.writestr("../escape", b"bad")
            with self.assertRaisesRegex(ValueError, "unsafe ZIP entry"):
                prepare(source, destination)

    @unittest.skipUnless(shutil.which("keytool") and shutil.which("jarsigner"), "JDK signing tools are unavailable")
    def test_stripped_fixture_can_be_resigned_and_verified_once(self) -> None:
        with tempfile.TemporaryDirectory() as temporary:
            root = Path(temporary)
            source = root / "input.aab"
            unsigned = root / "unsigned.aab"
            signed = root / "signed.aab"
            keystore = root / "fixture.jks"
            with zipfile.ZipFile(source, "w") as bundle:
                bundle.writestr("BundleConfig.pb", b"bundle-config")
                bundle.writestr("base/manifest/AndroidManifest.xml", b"fixture-manifest")
                bundle.writestr("base/dex/classes.dex", b"fixture-dex")
                bundle.writestr("META-INF/MANIFEST.MF", b"Name: base/dex/classes.dex\r\nSHA-256-Digest: old\r\n\r\n")
                bundle.writestr("META-INF/OLD.SF", b"old signature")
                bundle.writestr("META-INF/OLD.RSA", b"old signature block")
            prepare(source, unsigned)
            environment = os.environ.copy()
            environment["FIXTURE_STOREPASS"] = "fixture-only-password"
            environment["FIXTURE_KEYPASS"] = "fixture-only-password"
            subprocess.run(
                ["keytool", "-genkeypair", "-noprompt", "-keystore", str(keystore), "-storetype", "JKS",
                 "-storepass:env", "FIXTURE_STOREPASS", "-alias", "upload", "-keypass:env", "FIXTURE_KEYPASS",
                 "-keyalg", "RSA", "-keysize", "2048", "-validity", "2",
                 "-dname", "CN=Daylight AAB Fixture"],
                check=True, capture_output=True, text=True, env=environment,
            )
            subprocess.run(
                ["jarsigner", "-keystore", str(keystore), "-storepass:env", "FIXTURE_STOREPASS",
                 "-keypass:env", "FIXTURE_KEYPASS", "-digestalg", "SHA-256", "-signedjar", str(signed),
                 str(unsigned), "upload"],
                check=True, capture_output=True, text=True, env=environment,
            )
            verified = subprocess.run(
                ["jarsigner", "-verify", "-verbose", "-certs", str(signed)],
                check=True, capture_output=True, text=True,
            )
            self.assertIn("jar verified", verified.stdout + verified.stderr)
            verification_output = root / "jarsigner-verify.txt"
            verification_output.write_text(verified.stdout + verified.stderr, encoding="utf-8")
            self.assertEqual(verify_aab_coverage(signed, verification_output), 3)
            with zipfile.ZipFile(signed) as result:
                names = [name.upper() for name in result.namelist()]
                self.assertEqual(sum(name.startswith("META-INF/") and name.endswith(".SF") for name in names), 1)
                self.assertEqual(sum(name.startswith("META-INF/") and name.endswith((".RSA", ".DSA", ".EC")) for name in names), 1)
                self.assertIn("META-INF/MANIFEST.MF", names)
                signature_file = next(name for name in result.namelist() if name.upper().endswith(".SF"))
                signature_contents = result.read(signature_file).decode("utf-8")
                self.assertIn("SHA-256-Digest-Manifest:", signature_contents)
                manifest_contents = result.read("META-INF/MANIFEST.MF").decode("utf-8")
                self.assertIn("Name: BundleConfig.pb", manifest_contents)
                self.assertIn("Name: base/manifest/AndroidManifest.xml", manifest_contents)
                self.assertIn("Name: base/dex/classes.dex", manifest_contents)
                self.assertEqual(result.read("base/dex/classes.dex"), b"fixture-dex")


if __name__ == "__main__":
    unittest.main()
