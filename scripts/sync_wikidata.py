#!/usr/bin/env python3
"""Enrich existing catalog records with verified Wikidata entity identifiers.

This updater never downloads media, scrapes streaming pages, or invents stream URLs.
It only attaches a Wikidata QID after an exact title/alias match and a compatible
Wikidata instance-of class. Existing user-entered metadata is never overwritten.
"""
import datetime as dt
import json
import re
import sys
import time
import email.utils
import urllib.error
import urllib.parse
import urllib.request
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
CATALOG = ROOT / "catalog.json"
API = "https://www.wikidata.org/w/api.php"
USER_AGENT = "ArabicVODLibraryMetadataSync/1.0 (GitHub Actions; metadata-only)"
MIN_REQUEST_INTERVAL = 1.1
MAX_RETRIES = 5
_LAST_REQUEST_AT = 0.0
_SEARCH_CACHE = {}
MOVIE_CLASSES = {"Q11424", "Q506240", "Q24869"}
SERIES_CLASSES = {"Q5398426", "Q581714", "Q63952888", "Q21191270"}
EPISODE_CLASSES = {"Q21191270", "Q1983062"}


def api_json(params):
    """Make paced Wikidata requests and respect server throttling."""
    global _LAST_REQUEST_AT
    url = API + "?" + urllib.parse.urlencode(params)
    for attempt in range(MAX_RETRIES + 1):
        wait = MIN_REQUEST_INTERVAL - (time.monotonic() - _LAST_REQUEST_AT)
        if wait > 0:
            time.sleep(wait)
        request = urllib.request.Request(
            url,
            headers={"User-Agent": USER_AGENT, "Accept": "application/json"},
        )
        _LAST_REQUEST_AT = time.monotonic()
        try:
            with urllib.request.urlopen(request, timeout=30) as response:
                return json.loads(response.read().decode("utf-8"))
        except urllib.error.HTTPError as exc:
            if exc.code not in (429, 503) or attempt >= MAX_RETRIES:
                raise
            retry_after = exc.headers.get("Retry-After", "")
            delay = None
            if retry_after:
                try:
                    delay = max(0.0, float(retry_after))
                except ValueError:
                    try:
                        retry_date = email.utils.parsedate_to_datetime(retry_after)
                        delay = max(0.0, (retry_date - dt.datetime.now(dt.timezone.utc)).total_seconds())
                    except (TypeError, ValueError, OverflowError):
                        delay = None
            if delay is None:
                delay = min(60.0, 2.0 ** (attempt + 1))
            print(f"WARNING: Wikidata HTTP {exc.code}; retrying in {delay:.1f}s (attempt {attempt + 1}/{MAX_RETRIES})")
            time.sleep(delay)
    raise RuntimeError("Wikidata request retries exhausted")


def normalized(value):
    return re.sub(r"\s+", " ", value or "").strip().casefold()


def search_exact(title):
    if not title:
        return None
    cache_key = normalized(title)
    if cache_key in _SEARCH_CACHE:
        return _SEARCH_CACHE[cache_key]
    data = api_json({
        "action": "wbsearchentities",
        "search": title,
        "language": "en",
        "uselang": "en",
        "type": "item",
        "limit": 8,
        "format": "json",
    })
    wanted = normalized(title)
    for hit in data.get("search", []):
        names = [hit.get("label", "")]
        names.extend(hit.get("aliases", []))
        if wanted not in {normalized(name) for name in names}:
            continue
        qid = hit.get("id", "")
        if re.fullmatch(r"Q[1-9][0-9]*", qid):
            _SEARCH_CACHE[cache_key] = qid
            return qid
    _SEARCH_CACHE[cache_key] = None
    return None


def entity_is_compatible(entity, item_type):
    claims = entity.get("claims", {})
    instance_ids = {
        claim.get("mainsnak", {}).get("datavalue", {}).get("value", {}).get("id")
        for claim in claims.get("P31", [])
    }
    if item_type == "movie":
        return bool(instance_ids & MOVIE_CLASSES)
    if item_type == "series":
        return bool(instance_ids & SERIES_CLASSES)
    if item_type == "episode":
        return bool(instance_ids & EPISODE_CLASSES)
    return False


def year_matches(entity, expected_year):
    if not expected_year:
        return True
    dates = entity.get("claims", {}).get("P577", [])
    years = set()
    for claim in dates:
        value = claim.get("mainsnak", {}).get("datavalue", {}).get("value", {})
        raw = value.get("time", "")
        match = re.match(r"^[+-]?(\d{4})-", raw)
        if match:
            years.add(int(match.group(1)))
    return not years or any(abs(year - int(expected_year)) <= 1 for year in years)


def main():
    data = json.loads(CATALOG.read_text(encoding="utf-8"))
    if not isinstance(data, dict) or not isinstance(data.get("items"), list):
        raise ValueError("catalog.json must contain an items array")

    attached = 0
    skipped = 0
    for item in data["items"]:
        if item.get("wikidata_id"):
            skipped += 1
            continue
        qid = None
        for title in (item.get("original_title"), item.get("title")):
            if not title:
                continue
            try:
                qid = search_exact(title)
            except Exception as exc:
                print(f"UNVERIFIED: {item.get('id')}: Wikidata search failed: {exc}")
                qid = None
            if qid:
                break
        if not qid:
            skipped += 1
            continue
        try:
            entity_data = api_json({
                "action": "wbgetentities",
                "ids": qid,
                "props": "labels|claims",
                "languages": "en|ar",
                "format": "json",
            })
            entity = entity_data.get("entities", {}).get(qid, {})
            if not entity or not entity_is_compatible(entity, item.get("type")):
                print(f"UNVERIFIED: {item.get('id')}: Wikidata class mismatch ({qid})")
                skipped += 1
                continue
            if not year_matches(entity, item.get("year")):
                print(f"UNVERIFIED: {item.get('id')}: Wikidata year mismatch ({qid})")
                skipped += 1
                continue
            item["wikidata_id"] = qid
            item["wikidata_url"] = f"https://www.wikidata.org/wiki/{qid}"
            item["metadata_provider"] = "Wikidata"
            attached += 1
            print(f"PASS: {item.get('id')} -> {qid}")
        except Exception as exc:
            print(f"UNVERIFIED: {item.get('id')}: entity verification failed: {exc}")
            skipped += 1

    if attached:
        data["updated_at"] = dt.datetime.now(dt.timezone.utc).date().isoformat()
        CATALOG.write_text(json.dumps(data, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
    else:
        print("No verified metadata changes; catalog left untouched.")
    print(f"Metadata sync: {attached} identifier(s) attached; {skipped} skipped")
    return 0


if __name__ == "__main__":
    sys.exit(main())
