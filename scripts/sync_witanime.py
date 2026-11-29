#!/usr/bin/env python3
"""Refresh public anime metadata links from WitAnime's visible homepage only."""
import datetime as dt
import json
import sys
import urllib.error
import urllib.parse
import urllib.request
import urllib.robotparser
from html.parser import HTMLParser
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
OUTPUT = ROOT / "anime_discovery.json"
BASE = "https://witanime.onl/"
HOST = urllib.parse.urlparse(BASE).netloc
UA = "ArabicVODLibraryMetadataSync/1.0 (+https://github.com/osaidsiam12-prog/vod; metadata-only)"


class LinkParser(HTMLParser):
    def __init__(self):
        super().__init__()
        self.links = []
        self.current = None

    def handle_starttag(self, tag, attrs):
        attrs = dict(attrs)
        if tag == "a":
            href = attrs.get("href", "")
            if href:
                self.current = {"href": href, "parts": [], "title": attrs.get("title") or attrs.get("aria-label") or ""}

    def handle_data(self, data):
        if self.current is not None:
            self.current["parts"].append(data)

    def handle_endtag(self, tag):
        if tag == "a" and self.current is not None:
            self.current["text"] = " ".join(" ".join(self.current["parts"]).split())
            self.links.append(self.current)
            self.current = None


def get(url, timeout=20):
    request = urllib.request.Request(url, headers={"User-Agent": UA, "Accept": "text/html"})
    with urllib.request.urlopen(request, timeout=timeout) as response:
        if response.status != 200:
            raise RuntimeError(f"HTTP {response.status}")
        return response.read().decode("utf-8", errors="replace")


def main():
    try:
        robots = urllib.robotparser.RobotFileParser()
        robots.set_url(urllib.parse.urljoin(BASE, "/robots.txt"))
        robots.read()
        if not robots.can_fetch(UA, BASE):
            print("UNVERIFIED: robots.txt disallows automated retrieval; snapshot unchanged.")
            return 0
        html = get(BASE)
    except (urllib.error.URLError, TimeoutError, OSError, RuntimeError) as exc:
        print(f"UNVERIFIED: homepage unavailable ({exc}); snapshot unchanged.")
        return 0

    parser = LinkParser()
    parser.feed(html)
    anime, episodes = {}, {}
    for link in parser.links:
        url = urllib.parse.urljoin(BASE, link["href"].strip())
        parsed = urllib.parse.urlparse(url)
        if parsed.scheme not in ("http", "https") or parsed.netloc != HOST:
            continue
        path = parsed.path.lower()
        title = (link.get("title") or link.get("text") or "").strip()
        if not title or len(title) > 180:
            continue
        if "/anime/" in path and not any(x in path for x in ("/watch", "/player", "/embed")):
            anime[url] = {"title": title, "detail_url": url, "source_status": "listed"}
        elif "/episode/" in path and not any(x in path for x in ("/watch", "/player", "/embed")):
            episodes[url] = {"title": title, "detail_url": url}

    if not anime and not episodes:
        print("UNVERIFIED: no recognizable public title links; snapshot unchanged.")
        return 0

    try:
        existing = json.loads(OUTPUT.read_text(encoding="utf-8")) if OUTPUT.exists() else {}
    except (OSError, json.JSONDecodeError):
        existing = {}

    existing.update({
        "schema_version": 1,
        "source_id": "witanime-onl",
        "source_homepage": BASE,
        "observed_at": dt.datetime.now(dt.timezone.utc).isoformat(timespec="seconds"),
        "purpose": "metadata_discovery_only",
        "disclaimer": "Public metadata and detail-page links only. No player or video URLs. Subtitle, dubbing, and redistribution rights are not inferred.",
        "latest_anime": list(anime.values())[:100] if anime else existing.get("latest_anime", []),
        "latest_episodes": list(episodes.values())[:100] if episodes else existing.get("latest_episodes", []),
        "verification": {
            "arabic_subtitles": "unknown",
            "arabic_dubbing": "unknown",
            "playback_urls": "not_collected",
            "rights_to_redistribute": "not_established"
        }
    })
    OUTPUT.write_text(json.dumps(existing, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
    print(f"PASS: {len(anime)} anime page(s), {len(episodes)} episode page(s) refreshed.")
    return 0


if __name__ == "__main__":
    sys.exit(main())
