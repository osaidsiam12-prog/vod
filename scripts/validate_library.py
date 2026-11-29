#!/usr/bin/env python3
"""Validate the VOD M3U playlist and JSON catalog; optionally probe stream URLs."""
import json
import re
import sys
import urllib.error
import urllib.request
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
PLAYLIST = ROOT / "playlist.m3u"
CATALOG = ROOT / "catalog.json"
URL_RE = re.compile(r"^https?://", re.IGNORECASE)

def fail(message):
    print(f"FAIL: {message}")
    return False

def load_playlist():
    if not PLAYLIST.exists():
        return None, fail("playlist.m3u is missing")
    lines = [line.strip() for line in PLAYLIST.read_text(encoding="utf-8-sig").splitlines() if line.strip()]
    if not lines or lines[0] != "#EXTM3U":
        return None, fail("playlist must start with #EXTM3U")
    entries = []
    pending_info = False
    for line in lines[1:]:
        if line.startswith("#EXTINF:"):
            if pending_info:
                return None, fail("an #EXTINF entry has no URL before the next #EXTINF")
            pending_info = True
        elif line.startswith("#"):
            continue
        else:
            if not URL_RE.match(line):
                return None, fail(f"unsupported or invalid URL: {line}")
            if not pending_info:
                return None, fail(f"URL has no preceding #EXTINF: {line}")
            entries.append(line)
            pending_info = False
    if pending_info:
        return None, fail("last #EXTINF entry has no URL")
    print(f"PASS: M3U syntax ({len(entries)} URL(s))")
    return entries, True

def validate_catalog():
    if not CATALOG.exists():
        return fail("catalog.json is missing")
    try:
        data = json.loads(CATALOG.read_text(encoding="utf-8"))
    except (UnicodeDecodeError, json.JSONDecodeError) as exc:
        return fail(f"catalog.json is invalid: {exc}")
    if not isinstance(data, dict) or not isinstance(data.get("items"), list):
        return fail("catalog.json must be an object containing an items array")
    seen = set()
    for index, item in enumerate(data["items"]):
        if not isinstance(item, dict):
            return fail(f"catalog item {index} must be an object")
        for field in ("id", "title", "type"):
            if not item.get(field):
                return fail(f"catalog item {index} is missing {field}")
        if item["type"] not in ("movie", "series", "episode"):
            return fail(f"catalog item {index} has unsupported type")
        if item["id"] in seen:
            return fail(f"duplicate catalog id: {item['id']}")
        seen.add(item["id"])
        url = item.get("stream_url")
        if url and not URL_RE.match(url):
            return fail(f"catalog item {index} has an invalid stream_url")
    print(f"PASS: catalog JSON ({len(data['items'])} item(s))")
    return True

def probe(url):
    request = urllib.request.Request(url, headers={"User-Agent": "Arabic-VOD-Library-Link-Checker/1.0", "Range": "bytes=0-0"})
    try:
        with urllib.request.urlopen(request, timeout=12) as response:
            return response.status, response.geturl()
    except urllib.error.HTTPError as exc:
        # Some streaming servers reject Range; a 403/405/416 still indicates a responding server.
        return exc.code, url
    except Exception as exc:
        return None, str(exc)

def main():
    urls, playlist_ok = load_playlist()
    catalog_ok = validate_catalog()
    if urls is None or not playlist_ok or not catalog_ok:
        return 1
    failed = 0
    for url in urls:
        status, detail = probe(url)
        if status is not None and 200 <= status < 400:
            print(f"PASS: {status} {url}")
        elif status in (403, 405, 416):
            print(f"UNVERIFIED: server responded {status} (may block automated probes): {url}")
        else:
            print(f"FAIL: {url} -> {detail}")
            failed += 1
    print(f"Link check: {len(urls) - failed}/{len(urls)} passed or responded; {failed} failed")
    return 1 if failed else 0

if __name__ == "__main__":
    sys.exit(main())
