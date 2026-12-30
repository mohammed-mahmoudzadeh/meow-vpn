#!/usr/bin/env bash
# Downloads the Iran geo databases into the app assets. Run again to update them.
set -euo pipefail
DEST="$(cd "$(dirname "$0")/../.." && pwd)/app/src/main/assets/geo"
BASE="https://raw.githubusercontent.com/Chocolate4U/Iran-v2ray-rules/release"
mkdir -p "$DEST"
for f in geoip.dat geosite.dat; do
  curl -fL --retry 3 -o "$DEST/$f.tmp" "$BASE/$f"
  mv "$DEST/$f.tmp" "$DEST/$f"
done
ls -lh "$DEST"
