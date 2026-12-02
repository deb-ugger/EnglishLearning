#!/usr/bin/env bash
set -euo pipefail

base=/srv/mine-english/mine-english
stage=${1:?Missing release staging directory}
apk=${2:?Missing APK filename}
[[ "$stage" =~ ^/srv/mine-english/mine-english/\.incoming\.[a-zA-Z0-9]+$ && -d "$stage" ]]
[[ "$apk" =~ ^mine-english-[0-9]+\.apk$ ]]

exec 9>"$base/.publish-lock"
flock -x 9
python3 - "$base" "$stage" "$apk" <<'PY'
import base64
import hashlib
import json
import os
from pathlib import Path
import sys

root, incoming = map(Path, sys.argv[1:3])
name = sys.argv[3]

def payload(path):
    return json.loads(base64.b64decode(json.loads(path.read_bytes())["payload"], validate=True))

manifest = incoming / "update.json"
apk = incoming / name
candidate = payload(manifest)
if (candidate.get("format") != 1 or candidate.get("packageName") != "com.mineenglish.fieldbook"
        or name != f"mine-english-{candidate['versionCode']}.apk"
        or apk.stat().st_size != candidate["size"]
        or hashlib.sha256(apk.read_bytes()).hexdigest() != candidate["sha256"]):
    raise SystemExit("The uploaded package does not match its release manifest")

live = root / "update.json"
if live.exists():
    previous = payload(live)
    if candidate["versionCode"] < previous["versionCode"]:
        raise SystemExit("Cannot publish a release older than the current version")

final_apk = root / name
if final_apk.exists():
    if hashlib.sha256(final_apk.read_bytes()).hexdigest() != candidate["sha256"]:
        raise SystemExit("This version code is already bound to a different APK")
    apk.unlink()
else:
    apk.chmod(0o644)
    os.replace(apk, final_apk)
manifest.chmod(0o644)
os.replace(manifest, live)
print(f"Published {candidate['versionName']} (code {candidate['versionCode']})")
PY
rm -f -- "$stage/publish-release.sh"
rmdir -- "$stage"
