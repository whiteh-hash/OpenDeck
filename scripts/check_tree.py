#!/usr/bin/env python3
"""Audits the repository tree: implemented vs scaffold placeholder files.

Prints a per-directory table and a summary. Exit code is always 0 (audit
informational), unless --strict is passed: then non-zero scaffold presence
fails CI so stale placeholders cannot creep back in unnoticed.
"""
import argparse
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
# Built dynamically so this auditor does not flag its own source.
MARKER = "OPENDECK" + " PLACEHOLDER"


def audit() -> list[tuple[str, int, int]]:
    rows: list[tuple[str, int, int]] = []
    for directory in sorted(p for p in ROOT.iterdir() if p.is_dir() and p.name != ".git"):
        implemented = scaffold = 0
        for path in directory.rglob("*"):
            if not path.is_file() or path.is_symlink():
                continue
            if any(part in {"build", ".gradle", ".cxx", "generated"} for part in path.parts):
                continue
            try:
                text = path.read_text(encoding="utf-8", errors="replace")
            except OSError:
                continue
            # True placeholders START with the marker; docs that merely mention
            # the term (AGENTS.md) are implemented content.
            if text.lstrip().startswith(MARKER):
                scaffold += 1
            elif path.suffix in {".java", ".cpp", ".hpp", ".py", ".sh", ".ts", ".js", ".md", ".xml", ".gradle"}:
                implemented += 1
        rows.append((directory.name, implemented, scaffold))
    return rows


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--strict", action="store_true", help="fail if any scaffold placeholder remains")
    args = parser.parse_args()

    rows = audit()
    total_implemented = total_scaffold = 0
    print(f"{'directory':<14} {'implemented':>11} {'scaffold':>9}")
    for name, implemented, scaffold in rows:
        total_implemented += implemented
        total_scaffold += scaffold
        flag = "  <-- scaffold" if scaffold else ""
        print(f"{name:<14} {implemented:>11} {scaffold:>9}{flag}")
    print(f"{'TOTAL':<14} {total_implemented:>11} {total_scaffold:>9}")
    if args.strict and total_scaffold:
        print("STRICT: scaffold placeholders present", file=sys.stderr)
        return 1
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
