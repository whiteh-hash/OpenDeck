#!/usr/bin/env python3
"""Refreshes the pinned Kali release identities in KaliIso.java.

The live ARM64 ISO is only published via .torrent (no direct HTTP), so the
size and torrent digest are taken from the official .torrent itself:
  - SHA256SUMS at cdimage.kali.org verifies the ISO digest,
  - the .torrent at kali.download/base-images verifies TORRENT_SHA256 and
    carries the exact ISO byte length (bencode info:length).

Usage: scripts/make_rootfs.py [release]   e.g. scripts/make_rootfs.py 2026.4
"""
import argparse
import hashlib
import re
import sys
import urllib.request
from pathlib import Path

KALI_ISO = Path(__file__).resolve().parent.parent / "app/src/main/java/com/opendeck/app/KaliIso.java"
SUMS_URL = "https://cdimage.kali.org/kali-{release}/SHA256SUMS"
TORRENT_URL = "https://kali.download/base-images/kali-{release}/{name}.torrent"


def fetch_sums(release: str) -> dict[str, str]:
    with urllib.request.urlopen(SUMS_URL.format(release=release), timeout=30) as response:
        text = response.read().decode("utf-8")
    sums = {}
    for line in text.splitlines():
        digest, _, name = line.partition("  ")
        name = name.strip().lstrip("*").strip()
        if name and len(digest) == 64:
            sums[name] = digest.lower()
    return sums


def fetch_torrent(release: str, name: str) -> tuple[str, int]:
    url = TORRENT_URL.format(release=release, name=name)
    with urllib.request.urlopen(url, timeout=30) as response:
        data = response.read()
    digest = hashlib.sha256(data).hexdigest()
    return digest, bencode_length(data)


def bencode_length(data: bytes) -> int:
    """Extracts info:length from a bencoded torrent (single-file torrents)."""
    match = re.search(rb"6:lengthi([0-9]+)e", data)
    if not match:
        raise ValueError("torrent does not carry info:length (multi-file?)")
    return int(match.group(1))


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("release", nargs="?", default="2026.4", help="Kali release, e.g. 2026.4")
    parser.add_argument("--check", action="store_true", help="only verify the pins against upstream")
    args = parser.parse_args()

    release = args.release
    file_name = f"kali-linux-{release}-live-arm64.iso"
    print(f"Fetching {SUMS_URL.format(release=release)}")
    sums = fetch_sums(release)
    iso_sum = sums.get(file_name)
    torrent_sum_expected = sums.get(file_name + ".torrent")
    if not iso_sum or not torrent_sum_expected:
        print(f"ERROR: live-arm64 entries missing for {release}: {sorted(sums)}", file=sys.stderr)
        return 1

    torrent_digest, iso_bytes = fetch_torrent(release, file_name)
    if torrent_digest != torrent_sum_expected:
        print(f"ERROR: torrent digest mismatch: mirror {torrent_digest} vs SHA256SUMS {torrent_sum_expected}",
              file=sys.stderr)
        return 1

    source = KALI_ISO.read_text(encoding="utf-8")
    print(f"ISO      {file_name}  {iso_sum}  {iso_bytes} bytes")
    print(f"TORRENT  {file_name}.torrent  {torrent_digest}")

    if args.check:
        ok = iso_sum in source and torrent_digest in source and str(iso_bytes) in source
        print("PINS-OK" if ok else "PINS-DIFFER")
        return 0 if ok else 1

    updates = [
        (r'FILE_NAME = "kali-linux-[^"]+"', f'FILE_NAME = "{file_name}"'),
        (r'SHA256 = "[0-9a-f]{64}"', f'SHA256 = "{iso_sum}"'),
        (r'TORRENT_URL = "[^"]+"',
         f'TORRENT_URL = "https://kali.download/base-images/kali-{release}/" + TORRENT_FILE_NAME'),
        (r'TORRENT_SHA256 = "[0-9a-f]{64}"', f'TORRENT_SHA256 = "{torrent_digest}"'),
        (r'ISO_BYTES = \d+L', f'ISO_BYTES = {iso_bytes}L'),
    ]
    for pattern, replacement in updates:
        if not re.search(pattern, source):
            print(f"ERROR: pin pattern not found: {pattern}", file=sys.stderr)
            return 1
        source = re.sub(pattern, replacement, source, count=1)
    KALI_ISO.write_text(source, encoding="utf-8")
    print(f"Updated {KALI_ISO}")
    print("Remember to verify TORRENT_TRACKERS against the fresh .torrent before release.")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
