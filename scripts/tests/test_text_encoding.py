"""Regression checks for text corruption detection."""
import sys
import unittest
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
from check_text_encoding import BROKEN_TEXT


class TextEncodingTest(unittest.TestCase):
    def test_valid_multilingual_text(self):
        samples = [
            "\u00c2m thanh", "caf\u00e9", "Portugu\u00eas", "Espa\u00f1ol",
            "\u0939\u093f\u0928\u094d\u0926\u0940", "\u0627\u0644\u0639\u0631\u0628\u064a\u0629",
            "\u4e2d\u6587", "\U0001f3ac", "Season 1 \u00b7 Episode 2", "\u00c3",
        ]
        for text in samples:
            with self.subTest(text=ascii(text)):
                self.assertIsNone(BROKEN_TEXT.search(text))

    def test_corrupted_text_is_detected(self):
        samples = [
            "caf\u00c3\u00a9", "\u00c2\u00b7", "\u00c3\u201a\u00c2\u00b7",
            "\u00e2\u20ac\u00a6", "\u00f0\u0178\u02dc\u20ac", "\ufffd", "text\u0085broken",
        ]
        for text in samples:
            with self.subTest(text=ascii(text)):
                self.assertIsNotNone(BROKEN_TEXT.search(text))


if __name__ == "__main__":
    unittest.main()
