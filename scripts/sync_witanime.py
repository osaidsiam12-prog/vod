#!/usr/bin/env python3
"""Refresh bounded, public WitAnime listing metadata; never collect player/video URLs."""
import datetime as dt
import json
import sys
import time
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
UA = "ArabicVODLibraryMetadataSync/1.1 (+https://github.com/osaidsiam12-prog/vod; metadata-only)"
MAX_LISTING_PAGES = 5
MAX_ITEMS = 150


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


def fetch(url, timeout=20):
    request = urllib.request.Request(url, headers={"User-Agent": UA, "Accept": "text/html"})
    with urllib.request.urlopen(request, timeout=timeout) as response:
        if response.status != 200:
            raise RuntimeError(f"HTTP {response.status}")
        content_type = response.headers.get("Content-Type", "")
        if "html" not in content_type.lower():
            raise RuntimeError(f"unexpected content type: {content_type}")
        return response.read().decode("utf-8", errors="replace")


def normalize_url(href, base_url):
    url = urllib.parse.urljoin(base_url, href.strip())
    parsed = urllib.parse.urlparse(url)
    if parsed.scheme not in ("http", "https") or parsed.netloc != HOST:
        return None
    # Drop tracking/query/fragment; only public page paths are retained.
    return urllib.parse.urlunparse((parsed.scheme, parsed.netloc, parsed.path, "", "", ""))


def main():
    robots = urllib.robotparser.RobotFileParser()
    robots.set_url(urllib.parse.urljoin(BASE, "/robots.txt"))
    try:
        robots.read()
    except (urllib.error.URLError, TimeoutError, OSError) as exc:
        print(f"UNVERIFIED: robots.txt unavailable ({exc}); snapshot unchanged.")
        return 0

    # Start with known public listing pages. Pagination is discovered from their HTML.
    queue = [BASE, urllib.parse.urljoin(BASE, "/anime/"), urllib.parse.urljoin(BASE, "/episode/")]
    visited = set()
    anime, episodes = {}, {}
    failures = []

    while queue and len(visited) < MAX_LISTING_PAGES:
        page_url = queue.pop(0)
        page_url = normalize_url(page_url, BASE)
        if not page_url or page_url in visited:
            continue
        visited.add(page_url)
        if not robots.can_fetch(UA, page_url):
            failures.append(f"robots disallowed {urllib.parse.urlparse(page_url).path}")
            continue
        try:
            html = fetch(page_url)
        except (urllib.error.URLError, TimeoutError, OSError, RuntimeError) as exc:
            failures.append(f"{page_url}: {exc}")
            continue

        parser = LinkParser()
        parser.feed(html)
        for link in parser.links:
            url = normalize_url(link.get("href", ""), page_url)
            if not url:
                continue
            parsed = urllib.parse.urlparse(url)
            path = parsed.path.lower().rstrip("/")
            title = (link.get("title") or link.get("text") or "").strip()
            if len(title) > 180:
                continue

            # Exclude pagination URLs from detail records.
            if path == "/episode/page" or path.startswith("/episode/page/") or path == "/anime/page" or path.startswith("/anime/page/"):
                continue

            # Listing cards sometimes expose only a type/year label. Prefer the
            # human-readable URL slug over saving that generic label.
            import re
            generic_title = (
                not title
                or title.isdigit()
                or title in ("إغلاق القائمة", "القائمة", "التالي", "السابق", "عرض المزيد")
                or bool(re.fullmatch(r"(?:مسلسل|فيلم|أونا|أوفا)?\\s*20\\d{2}", title))
            )
            if generic_title and (path.startswith("/anime/") or path.startswith("/episode/")):
                slug = urllib.parse.unquote(path.rsplit("/", 1)[-1])
                slug = re.sub(r"-الحلقة-\\d+.*$", "", slug)
                title = " ".join(part.capitalize() for part in slug.replace("-", " ").split())
            if not title:
                continue

            # Collect only title/episode detail pages, never player/embed/video endpoints.
            if path.startswith("/anime/") and path != "/anime" and not any(x in path for x in ("/watch", "/player", "/embed", "/download")):
                anime[url] = {"title": title, "detail_url": url, "source_status": "listed"}
            elif path.startswith("/episode/") and path != "/episode" and not any(x in path for x in ("/watch", "/player", "/embed", "/download")):
                episodes[url] = {"title": title, "detail_url": url}

            # Follow only bounded pagination links within the two listing sections.
            if len(visited) + len(queue) < MAX_LISTING_PAGES:
                if parsed.path.rstrip("/") in ("/anime", "/episode") or parsed.path.rstrip("/").startswith(("/anime/page/", "/episode/page/")):
                    if url not in visited and url not in queue:
                        queue.append(url)

        time.sleep(0.5)

    if not anime and not episodes:
        reason = "; ".join(failures[:3]) if failures else "no recognizable public detail links"
        print(f"UNVERIFIED: {reason}; snapshot unchanged.")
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
        "disclaimer": "Bounded public listing metadata and detail-page links only. No player, embed, download, or video URLs. Subtitle, dubbing, and redistribution rights are not inferred.",
        "discovery_scope": {
            "listing_pages_checked": sorted(visited),
            "listing_page_limit": MAX_LISTING_PAGES,
            "truncated": bool(queue),
            "fetch_warnings": failures[:10]
        },
        "latest_anime": list(anime.values())[:MAX_ITEMS] if anime else existing.get("latest_anime", []),
        "latest_episodes": list(episodes.values())[:MAX_ITEMS] if episodes else existing.get("latest_episodes", []),
        "verification": {
            "arabic_subtitles": "unknown",
            "arabic_dubbing": "unknown",
            "playback_urls": "not_collected",
            "rights_to_redistribute": "not_established"
        }
    })
    OUTPUT.write_text(json.dumps(existing, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
    print(f"PASS: checked {len(visited)} public listing page(s); refreshed {len(anime)} anime and {len(episodes)} episode detail link(s).")
    if failures:
        print(f"WARNING: {len(failures)} listing page(s) were skipped; see discovery_scope.fetch_warnings.")
    return 0


if __name__ == "__main__":
    sys.exit(main())
