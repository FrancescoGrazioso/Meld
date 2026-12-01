#!/usr/bin/env python3
"""
Spotify GQL hash checker.

Fetches the Spotify web player's JavaScript, reads the persisted-query hash of
every GraphQL operation Meld uses, and updates docs/spotify-gql-hashes.json.
The app reads that file from GitHub Pages when Spotify refuses a hash it has.

The web player is one main script plus hundreds of chunks loaded on demand.
Some operations live only in a chunk (search, the browse pages), so the chunks
are scanned for whatever the main script does not have. A chunk is named either
by its number or by a name the main script maps the number to
("xpui-routes-search", "browse-v2"): both forms are tried.

Runs daily from GitHub Actions. Exit codes:
  0  nothing changed
  1  error
  2  hashes updated (the workflow commits and publishes)
"""

import json
import re
import ssl
import sys
import urllib.request
from datetime import datetime, timezone
from pathlib import Path

SPOTIFY_HOME = "https://open.spotify.com"
CDN_BASE = "https://open.spotifycdn.com/cdn/build/web-player/"
USER_AGENT = (
    "Mozilla/5.0 (Windows NT 10.0; Win64; x64) "
    "AppleWebKit/537.36 (KHTML, like Gecko) Chrome/130.0.0.0 Safari/537.36"
)
HASHES_JSON = Path(__file__).resolve().parent.parent.parent / "docs" / "spotify-gql-hashes.json"

# Every operation the app sends: SpotifyHashRegistry.BUNDLED in the shared module.
# An operation missing from the JSON is added to it the first time it is found.
TRACKED_OPERATIONS = [
    "profileAttributes",
    "libraryV3",
    "fetchPlaylist",
    "fetchLibraryTracks",
    "searchDesktop",
    "queryArtistOverview",
    "getAlbum",
    "queryWhatsNewFeed",
    "addToPlaylist",
    "removeFromPlaylist",
    "moveItemsInPlaylist",
    "editablePlaylists",
    "addToLibrary",
    "removeFromLibrary",
    "browsePage",
    "home",
]

# new Operation("name","query","<64 hex>",...) as the scripts spell it.
OPERATION = re.compile(r'"([A-Za-z][A-Za-z0-9_]{2,60})","(query|mutation)","([a-f0-9]{64})"')

# The chunks most likely to hold what the main script lacks, tried first.
LIKELY_CHUNKS = ("search", "browse", "library", "playlist", "album", "artist", "collection")


def fetch(url: str, timeout: int = 30) -> str:
    ctx = ssl.create_default_context()
    req = urllib.request.Request(url, headers={"User-Agent": USER_AGENT})
    with urllib.request.urlopen(req, timeout=timeout, context=ctx) as resp:
        return resp.read().decode("utf-8", errors="replace")


def find_bundle_url(html: str) -> str | None:
    match = re.search(r"(https://open\.spotifycdn\.com/cdn/build/web-player/web-player\.[a-f0-9]+\.js)", html)
    return match.group(1) if match else None


def extract_operations(js: str) -> dict[str, tuple[str, str]]:
    """{operation: (hash, type)} for every operation a script declares."""
    return {name: (hash_val, op_type) for name, op_type, hash_val in OPERATION.findall(js)}


def chunk_files(js: str) -> list[str]:
    """
    The file names of the chunks loaded on demand, the likely ones first.

    The main script builds them as (name-or-number) + "." + hash + ".js" from two
    maps keyed by chunk number. There is a second map of hashes for style sheets:
    its entries name no script, and fetching them simply fails.
    """
    hash_maps = re.findall(r'\{(\d+:"[a-f0-9]{8}"(?:,\d+:"[a-f0-9]{8}")*)\}', js)
    name_maps = re.findall(r'\{(\d+:"[A-Za-z][A-Za-z0-9~_.-]*"(?:,\d+:"[A-Za-z][A-Za-z0-9~_.-]*")*)\}', js)
    names: dict[str, str] = {}
    for found in name_maps:
        for chunk_id, name in re.findall(r'(\d+):"([^"]+)"', found):
            # A hash made only of letters would look like a name; names are longer or have a dash.
            if not re.fullmatch(r"[a-f0-9]{8}", name):
                names.setdefault(chunk_id, name)
    files: list[str] = []
    for found in sorted(hash_maps, key=len, reverse=True):
        for chunk_id, chunk_hash in re.findall(r'(\d+):"([a-f0-9]{8})"', found):
            name = f"{names.get(chunk_id, chunk_id)}.{chunk_hash}.js"
            if name not in files:
                files.append(name)
    return sorted(files, key=lambda name: 0 if any(word in name for word in LIKELY_CHUNKS) else 1)


def scan_chunks(files: list[str], missing: set[str], found: dict[str, tuple[str, str]]) -> None:
    """Looks in the chunks for the operations the main script does not declare."""
    scanned = 0
    for name in files:
        if not missing:
            break
        try:
            chunk_js = fetch(CDN_BASE + name, timeout=15)
        except Exception:
            continue
        scanned += 1
        for operation, entry in extract_operations(chunk_js).items():
            if operation in missing:
                found[operation] = entry
                missing.discard(operation)
                print(f"    Found {operation} in {name}")
    print(f"  Scanned {scanned} chunks; still missing: {sorted(missing) or 'none'}")


def load_current_json() -> dict:
    if HASHES_JSON.exists():
        return json.loads(HASHES_JSON.read_text("utf-8"))
    return {"schema_version": 1, "operations": {}}


def update_json(current: dict, found: dict[str, tuple[str, str]], bundle_id: str) -> tuple[dict, bool]:
    """The JSON with what was found; True when a hash or a status changed."""
    now = datetime.now(timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ")
    ops = current.get("operations", {})
    changed = False

    for name in TRACKED_OPERATIONS:
        if name not in ops and name in found:
            hash_val, op_type = found[name]
            print(f"  NEW: {name}")
            ops[name] = {
                "hash": hash_val,
                "previous_hash": None,
                "type": op_type,
                "status": "verified",
                "last_verified": now,
                "last_changed": None,
            }
            changed = True

    for name, data in ops.items():
        entry = found.get(name)
        if entry:
            new_hash, op_type = entry
            data["last_verified"] = now
            data["type"] = op_type
            if new_hash != data.get("hash"):
                print(f"  ROTATED: {name}\n    old: {data.get('hash')}\n    new: {new_hash}")
                data["previous_hash"] = data.get("hash")
                data["hash"] = new_hash
                data["status"] = "verified"
                data["last_changed"] = now
                changed = True
            elif data.get("status") != "verified":
                data["status"] = "verified"
                changed = True
        elif data.get("status") != "not_in_bundle":
            # The app ignores an entry so marked and uses the hash it was built with.
            print(f"  MISSING: {name} is in no script that was read")
            data["status"] = "not_in_bundle"
            data["last_verified"] = now
            changed = True

    current["last_updated"] = now
    current["bundle_id"] = bundle_id
    current["operations"] = ops
    return current, changed


def main() -> int:
    print("=== Spotify GQL hash checker ===\n")

    print("1. Fetching the web player page...")
    try:
        html = fetch(SPOTIFY_HOME)
    except Exception as e:
        print(f"   ERROR: {e}")
        return 1
    bundle_url = find_bundle_url(html)
    if not bundle_url:
        print("   ERROR: no web-player script in the page")
        return 1
    bundle_id = bundle_url.rsplit("/", 1)[-1]
    print(f"   Script: {bundle_id}")

    print("2. Fetching the main script...")
    try:
        js = fetch(bundle_url)
    except Exception as e:
        print(f"   ERROR: {e}")
        return 1
    found = extract_operations(js)
    print(f"   {len(js):,} bytes, {len(found)} operations")

    print("3. Loading the current JSON...")
    current = load_current_json()
    tracked = set(current.get("operations", {})) | set(TRACKED_OPERATIONS)
    missing = tracked - set(found)
    print(f"   Tracking {len(tracked)} operations, {len(missing)} not in the main script")

    if missing:
        print("4. Scanning the chunks loaded on demand...")
        files = chunk_files(js)
        print(f"   {len(files)} chunk files")
        scan_chunks(files, missing, found)

    print("5. Comparing...")
    updated, changed = update_json(current, found, bundle_id)
    HASHES_JSON.write_text(json.dumps(updated, indent=2, ensure_ascii=False) + "\n", encoding="utf-8")
    if changed:
        print(f"\n   JSON updated: {HASHES_JSON}")
        return 2
    print("\n   No hash changed; timestamps updated.")
    return 0


if __name__ == "__main__":
    sys.exit(main())
