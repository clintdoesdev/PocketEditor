#!/usr/bin/env bash
# Publishes the version set in app/build.gradle.kts, described by the newest entry in CHANGELOG.md.
#
#   1. Change the version in app/build.gradle.kts
#   2. Add an entry for it at the top of CHANGELOG.md
#   3. Commit and push, then run: tools/release.sh
#
# Phones with the app installed find the new version through update.json, which this script makes.
# Needs the GitHub CLI (gh), python3, and a local.properties with sdk.dir and signing (see README).
set -euo pipefail
cd "$(dirname "$0")/.."

repo=$(python3 -c 'import re; print(re.search(r"val repo = \"https://github.com/([^\"]+)\"", open("app/build.gradle.kts").read())[1])')
version=$(python3 -c 'import re; print(re.search(r"\?: \"([0-9]+\.[0-9]+\.[0-9]+)\"", open("app/build.gradle.kts").read())[1])')
tag="v$version"
out="build/release"

[ -z "$(git status --porcelain)" ] || { echo "Commit your changes first."; exit 1; }
grep -q "^## $version\b" CHANGELOG.md || { echo "CHANGELOG.md has no entry for $version."; exit 1; }
if gh release view "$tag" --repo "$repo" >/dev/null 2>&1; then echo "$tag is already published. Raise the version first."; exit 1; fi

./gradlew :core:test :app:assembleRelease

rm -rf "$out"; mkdir -p "$out"
apk="$out/PocketEditor-$version.apk"
cp app/build/outputs/apk/release/app-release.apk "$apk"

# Every release must carry the same signature, or phones will refuse to update.
sdk=$(sed -n 's/^sdk.dir=//p' local.properties)
signer=$(ls "$sdk"/build-tools/*/apksigner | tail -1)
found=$("$signer" verify --print-certs "$apk" 2>/dev/null | sed -n 's/^Signer #1 certificate SHA-256 digest: //p')
[ "$found" = "$(cat tools/certificate.sha256)" ] || { echo "This build is not signed with the release key."; exit 1; }

python3 - "$version" "$apk" "$out" "$repo" "$tag" <<'PY'
import hashlib, json, os, re, sys
version, apk, out, repo, tag = sys.argv[1:]
entry = re.split(r"^## ", open("CHANGELOG.md").read(), flags=re.M)[1:]
entry = next(e for e in entry if e.startswith(version))
notes = [l[2:].strip() for l in entry.splitlines() if l.startswith("- ")]
a, b, c = map(int, version.split("."))
data = open(apk, "rb").read()
feed = {"versionCode": a * 10000 + b * 100 + c, "versionName": version, "minSdk": 29,
        "apk": f"https://github.com/{repo}/releases/download/{tag}/{os.path.basename(apk)}",
        "sha256": hashlib.sha256(data).hexdigest(), "size": len(data), "notes": notes}
json.dump(feed, open(f"{out}/update.json", "w"), indent=2, ensure_ascii=False)
body = entry.split("\n", 1)[1].strip()
open(f"{out}/notes.md", "w").write(f"{body}\n\n**Install:** download `{os.path.basename(apk)}` on an Android 10 or newer phone (64-bit ARM) and open it. Later versions arrive inside the app.\n\nSHA-256: `{feed['sha256']}`\n")
PY

gh release create "$tag" "$apk" "$out/update.json" --repo "$repo" --target "$(git rev-parse HEAD)" --title "Pocket Editor $version" --notes-file "$out/notes.md"
echo "Published $tag."
