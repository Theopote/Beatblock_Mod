#!/usr/bin/env python3
"""Check Markdown relative file links and same-file heading anchors.

Scans README.md, CONTRIBUTING.md, CHANGELOG.md, docs/**/*.md (recursive,
including editor-evolution/ and artistic-evolution/), and
config/spotbugs/README.md, skipping docs/archive/ historical snapshots.
Exits non-zero if any relative file link or internal heading anchor is broken.
"""

from __future__ import annotations

import pathlib
import re
import sys
import urllib.parse

REPO_ROOT = pathlib.Path(__file__).resolve().parent.parent

LINK_RE = re.compile(r"(?<!!)\[[^\]]+\]\(([^)\s]+)(?:\s+\"[^\"]*\")?\)")
HEADING_RE = re.compile(r"^(#{1,6})\s+(.+?)\s*#*$")
FENCE_RE = re.compile(r"^(`{3,}|~{3,})")


def github_slug(heading: str) -> str:
    """Approximate GitHub Flavored Markdown heading slug (supports Unicode/CJK)."""
    text = heading.strip().lower()
    # Strip inline markdown formatting
    text = re.sub(r"`([^`]*)`", r"\1", text)
    text = re.sub(r"\[([^\]]+)\]\([^)]*\)", r"\1", text)
    # Keep word chars (Unicode letters/digits/underscore), spaces, and hyphens
    cleaned = []
    for ch in text:
        if ch.isalnum() or ch in (" ", "-", "_"):
            cleaned.append(ch)
    slug = "".join(cleaned).strip().replace(" ", "-")
    return slug


def collect_headings(md_path: pathlib.Path) -> set[str]:
    slugs: set[str] = set()
    counts: dict[str, int] = {}
    in_fence = False
    for line in md_path.read_text(encoding="utf-8").splitlines():
        if FENCE_RE.match(line.strip()):
            in_fence = not in_fence
            continue
        if in_fence:
            continue
        m = HEADING_RE.match(line)
        if not m:
            continue
        base = github_slug(m.group(2))
        if not base:
            continue
        idx = counts.get(base, 0)
        counts[base] = idx + 1
        slugs.add(base if idx == 0 else f"{base}-{idx}")
    return slugs


def iter_doc_files() -> list[pathlib.Path]:
    files: list[pathlib.Path] = []
    for name in ("README.md", "CONTRIBUTING.md", "CHANGELOG.md"):
        p = REPO_ROOT / name
        if p.is_file():
            files.append(p)
    docs_dir = REPO_ROOT / "docs"
    if docs_dir.is_dir():
        for p in sorted(docs_dir.rglob("*.md")):
            if p.is_file() and "archive" not in p.relative_to(docs_dir).parts:
                files.append(p)
    sb_readme = REPO_ROOT / "config" / "spotbugs" / "README.md"
    if sb_readme.is_file():
        files.append(sb_readme)
    return files


def check_file(md_path: pathlib.Path, heading_cache: dict[pathlib.Path, set[str]]) -> list[str]:
    errors: list[str] = []
    in_fence = False
    lines = md_path.read_text(encoding="utf-8").splitlines()
    for lineno, line in enumerate(lines, 1):
        if FENCE_RE.match(line.strip()):
            in_fence = not in_fence
            continue
        if in_fence:
            continue
        # Remove inline code spans before matching links
        stripped = re.sub(r"`[^`]*`", "", line)
        for match in LINK_RE.finditer(stripped):
            raw_target = match.group(1).strip()
            if not raw_target or raw_target.startswith(("http://", "https://", "mailto:", "file://")):
                continue
            target_part, _, anchor = raw_target.partition("#")
            target_part = urllib.parse.unquote(target_part)
            anchor = urllib.parse.unquote(anchor)

            if not target_part:
                # Same-file anchor
                headings = heading_cache.setdefault(md_path, collect_headings(md_path))
                if anchor and anchor.lower() not in headings:
                    rel = md_path.relative_to(REPO_ROOT).as_posix()
                    errors.append(f"{rel}:{lineno}: broken anchor '#{anchor}'")
                continue

            resolved = (md_path.parent / target_part).resolve()
            if not resolved.exists():
                rel = md_path.relative_to(REPO_ROOT).as_posix()
                errors.append(f"{rel}:{lineno}: missing target '{raw_target}'")
                continue

            if anchor and resolved.is_file() and resolved.suffix.lower() == ".md":
                headings = heading_cache.setdefault(resolved, collect_headings(resolved))
                if anchor.lower() not in headings:
                    rel = md_path.relative_to(REPO_ROOT).as_posix()
                    errors.append(f"{rel}:{lineno}: broken anchor '#{anchor}' in '{target_part}'")
    return errors


def main() -> int:
    docs = iter_doc_files()
    heading_cache: dict[pathlib.Path, set[str]] = {}
    all_errors: list[str] = []
    for doc in docs:
        all_errors.extend(check_file(doc, heading_cache))
    if all_errors:
        print(f"Found {len(all_errors)} broken doc link(s):", file=sys.stderr)
        for err in all_errors:
            print(f"  - {err}", file=sys.stderr)
        return 1
    print(f"Docs link check OK: {len(docs)} markdown files verified, 0 broken links.")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
