"""Offline tests for APK certificate fingerprint parsing."""
import unittest

from scripts.apk_cert_fingerprint import fingerprint_from_apksigner


V3_OUTPUT = """
Verifies
Verified using v1 scheme (JAR signing): false
Verified using v2 scheme (APK Signature Scheme v2): true
Verified using v3 scheme (APK Signature Scheme v3): true
V3.0 Signer: certificate DN: CN=XianStream Extensions, OU=Video, O=XianStream, C=PH
V3.0 Signer: certificate SHA-256 digest: 2816e62fcb030110289a4b6e8d4f9803134d8f9337a58c75fdb0dd5013fa4d26
V3.0 Signer: public key SHA-256 digest: b2f6bd218f73307c2260afb58aa44ed11e5fdec7a54c929b7895609ee99e61c4
"""


class FingerprintParseTests(unittest.TestCase):
    def test_reads_v3_certificate_digest_not_the_label(self):
        self.assertEqual(
            fingerprint_from_apksigner(V3_OUTPUT),
            "2816e62fcb030110289a4b6e8d4f9803134d8f9337a58c75fdb0dd5013fa4d26",
        )

    def test_missing_digest_raises(self):
        with self.assertRaises(ValueError):
            fingerprint_from_apksigner("Verified using v2 scheme: true")


if __name__ == "__main__":
    unittest.main()
