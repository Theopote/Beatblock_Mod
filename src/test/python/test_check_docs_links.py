"""Tests for scripts/check_docs_links.py recursive scanning (audit A29)."""
import importlib.util
import pathlib
import tempfile
import unittest

REPO_ROOT = pathlib.Path(__file__).resolve().parents[3]
spec = importlib.util.spec_from_file_location(
    "check_docs_links", REPO_ROOT / "scripts" / "check_docs_links.py")
check_docs_links = importlib.util.module_from_spec(spec)
spec.loader.exec_module(check_docs_links)


class CheckDocsLinksTest(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.root = pathlib.Path(self.tmp.name)
        self._orig_root = check_docs_links.REPO_ROOT
        check_docs_links.REPO_ROOT = self.root

    def tearDown(self):
        check_docs_links.REPO_ROOT = self._orig_root
        self.tmp.cleanup()

    def write(self, rel, text):
        path = self.root / rel
        path.parent.mkdir(parents=True, exist_ok=True)
        path.write_text(text, encoding="utf-8")
        return path

    def test_recursive_scan_includes_subdirs_and_skips_archive(self):
        self.write("docs/top.md", "# Top\n")
        self.write("docs/editor-evolution/EE.md", "# EE\n[ok](../top.md)\n")
        self.write("docs/archive/2026-06/old.md", "# Old\n[broken](missing.md)\n")
        files = [p.relative_to(self.root).as_posix()
                 for p in check_docs_links.iter_doc_files()]
        self.assertIn("docs/editor-evolution/EE.md", files)
        self.assertNotIn("docs/archive/2026-06/old.md", files)

    def test_broken_link_in_subdir_is_reported(self):
        self.write("docs/editor-evolution/EE.md", "# EE\n[broken](missing.md)\n")
        errors = []
        cache = {}
        for doc in check_docs_links.iter_doc_files():
            errors.extend(check_docs_links.check_file(doc, cache))
        self.assertEqual(1, len(errors))
        self.assertIn("docs/editor-evolution/EE.md:2", errors[0])


if __name__ == "__main__":
    unittest.main()
