#!/usr/bin/env bash
# Publishes a release that the app's Settings > Updates finds:
#   scripts/release.sh "What changed"   (bump versionCode and versionName in app/build.gradle.kts first)
# Needs keystore.properties (release signing), gh logged in, and JAVA_HOME at a JDK 17-21.
set -euo pipefail
cd "$(dirname "$0")/.."
notes="${1:-}"
code=$(sed -n 's/^ *versionCode = \([0-9]*\).*/\1/p' app/build.gradle.kts)
name=$(sed -n 's/^ *versionName = "\(.*\)".*/\1/p' app/build.gradle.kts)
tag="v$name"
[ -f keystore.properties ] || { echo "keystore.properties missing: release builds must be signed with the release key"; exit 1; }
if gh release view "$tag" >/dev/null 2>&1; then echo "$tag already exists: bump versionName/versionCode"; exit 1; fi
./gradlew -q testDebugUnitTest assembleRelease
out=build/release; mkdir -p "$out"
apk="$out/bkktv-$name.apk"
cp app/build/outputs/apk/release/app-release.apk "$apk"
sha=$(sha256sum "$apk" | cut -d' ' -f1)
repo=$(gh repo view --json nameWithOwner -q .nameWithOwner)
"$(command -v python3 >/dev/null && python3 -c "" 2>/dev/null && echo python3 || echo python)" - "$out/update.json" "$code" "$name" "https://github.com/$repo/releases/download/$tag/bkktv-$name.apk" "$sha" "$notes" <<'PY'
import json, sys
p, code, name, apk, sha, notes = sys.argv[1:]
json.dump({"versionCode": int(code), "versionName": name, "apk": apk, "sha256": sha, "notes": notes}, open(p, "w", encoding="utf-8"), ensure_ascii=False, indent=1)
PY
gh release create "$tag" "$apk" "$out/update.json" --title "BKK TV $name" --notes "${notes:-BKK TV $name}"
echo "published $tag ($code) sha256 $sha"
