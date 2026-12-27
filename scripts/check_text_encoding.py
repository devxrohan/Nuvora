#!/usr/bin/env python3
"""Check tracked source and resource files for broken UTF-8 text."""
import re
import subprocess
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
TEXT_EXTENSIONS = {
    ".kt", ".kts", ".java", ".xml", ".json", ".js", ".ts", ".html", ".css",
    ".py", ".ps1", ".yml", ".yaml", ".properties", ".txt", ".md", ".cpp",
    ".h", ".c", ".go", ".gradle", ".toml", ".pro", ".cmake", ".ini", ".bat", ".sh",
}
BROKEN_TEXT = re.compile(
    r"[\u0080-\u009f\ufffd]"
    r"|[\u00c2\u00c3][\u0080-\u00bf\u0192\u201a\u201e\u2020\u2021\u02c6\u2030"
    r"\u0160\u2039\u0152\u017d\u2018\u2019\u201c\u201d\u2022\u2013\u2014\u02dc"
    r"\u2122\u0161\u203a\u0153\u017e\u0178]"
    r"|\u00e2[\u0080-\u009f\u20ac\u2018\u2019\u201c\u201d\u2020\u2021\u0153\u0161\u02dc]"
    r"|\u00f0\u0178|\u00ef\u00bf\u00bd|\u00e0[\u00a4\u00a5]"
)


def check_source_encoding(root=ROOT):
    paths = subprocess.check_output(["git", "ls-files", "-z"], cwd=root).decode("utf-8").split("\0")
    errors = []
    inspected = 0
    for name in paths:
        path = root / name
        if path.suffix.lower() not in TEXT_EXTENSIONS or not path.is_file():
            continue
        inspected += 1
        try:
            content = path.read_bytes().decode("utf-8-sig")
        except UnicodeDecodeError:
            errors.append(f"{name}: invalid UTF-8")
            continue
        for line, text in enumerate(content.split("\n"), 1):
            if BROKEN_TEXT.search(text):
                errors.append(f"{name}:{line}: suspicious text encoding")
    for error in errors:
        print(error, file=sys.stderr)
    print(f"Source encoding: {inspected} text files checked, {len(errors)} issue(s)")
    return not errors


if __name__ == "__main__":
    sys.exit(0 if check_source_encoding() else 1)
