"""Tests for scripts/check_lang_keys.py value checks (audit A32)."""
import importlib.util
import pathlib
import unittest

REPO_ROOT = pathlib.Path(__file__).resolve().parents[3]
spec = importlib.util.spec_from_file_location(
    "check_lang_keys", REPO_ROOT / "scripts" / "check_lang_keys.py")
check_lang_keys = importlib.util.module_from_spec(spec)
spec.loader.exec_module(check_lang_keys)


class CheckLangKeysTest(unittest.TestCase):
    def test_consistent_values_pass(self):
        zh = {"a": "你好 %s", "b": "共 %1$d 个"}
        en = {"a": "Hello %s", "b": "%1$d total"}
        self.assertEqual([], check_lang_keys.value_errors(zh, en))

    def test_placeholder_mismatch_reported(self):
        errors = check_lang_keys.value_errors({"a": "你好 %s"}, {"a": "Hello"})
        self.assertEqual(1, len(errors))
        self.assertIn("placeholder mismatch", errors[0])

    def test_empty_and_non_string_reported(self):
        errors = check_lang_keys.value_errors(
            {"a": "  ", "b": 3}, {"a": "ok", "b": "ok"})
        self.assertEqual(2, len(errors))


if __name__ == "__main__":
    unittest.main()
