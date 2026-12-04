#!/usr/bin/env python3
"""Preview or publish catalog.json metadata to Supabase; never uploads media."""
import argparse
import json
import os
import sys
import urllib.error
import urllib.request
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--publish", action="store_true", help="upsert metadata into Supabase (default is dry-run)")
    args = parser.parse_args()

    catalog = json.loads((ROOT / "catalog.json").read_text(encoding="utf-8"))
    items = catalog.get("items")
    if catalog.get("schema_version") != 2 or not isinstance(items, list):
        raise SystemExit("Unsupported catalog schema; expected schema_version=2 and items[]")
    if any(not isinstance(item, dict) or not item.get("id") for item in items):
        raise SystemExit("Every catalog item must be an object with a non-empty id")
    ids = [item["id"] for item in items]
    if len(ids) != len(set(ids)):
        raise SystemExit("Duplicate catalog item IDs found")

    print("Catalog schema: v2")
    print("Items ready:", len(items))
    print("Media files uploaded: 0")
    if not args.publish:
        print("DRY RUN only. Re-run with --publish to send metadata to Supabase.")
        return

    base = os.environ.get("SUPABASE_URL", "").rstrip("/")
    key = os.environ.get("SUPABASE_SERVICE_ROLE_KEY", "")
    if not base or not key:
        raise SystemExit("Set SUPABASE_URL and SUPABASE_SERVICE_ROLE_KEY in the environment.")
    payload = [
        {"id": item["id"], "data": item, "is_published": True}
        for item in items
    ]
    request = urllib.request.Request(
        base + "/rest/v1/catalog_items?on_conflict=id",
        data=json.dumps(payload, ensure_ascii=False).encode("utf-8"),
        headers={
            "apikey": key,
            "Authorization": "Bearer " + key,
            "Content-Type": "application/json",
            "Prefer": "resolution=merge-duplicates,return=minimal"
        },
        method="POST",
    )
    try:
        with urllib.request.urlopen(request, timeout=45) as response:
            print("Supabase upsert status:", response.status)
            print("Published metadata rows:", len(items))
    except urllib.error.HTTPError as error:
        detail = error.read().decode("utf-8", errors="replace")
        print("Supabase rejected the import:", error.code, detail, file=sys.stderr)
        raise SystemExit(1)


if __name__ == "__main__":
    main()
