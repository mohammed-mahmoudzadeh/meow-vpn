#!/bin/sh
# Builds app/src/main/assets/geo/nsfw.dat. Needs git, curl, python3 and Go 1.24+.
set -eu

root=$(cd "$(dirname "$0")/../.." && pwd)
out="$root/app/src/main/assets/geo"
url="https://media.githubusercontent.com/media/zachlagden/Pi-hole-Optimized-Blocklists/main/lists/nsfw_abp.txt"
work=$(mktemp -d)
server=""
trap 'if [ -n "$server" ]; then kill "$server" 2>/dev/null || true; fi; rm -rf "$work"' EXIT
trap 'exit 1' INT TERM

git clone -q --depth 1 https://github.com/svobodacenter/domain-list-to-geosite.git "$work/tool"
curl -fL -o "$work/abp.txt" "$url"

# The converter takes plain domains only, so turn "||example.com^" into "example.com".
mkdir "$work/www"
sed -n 's/^||\([A-Za-z0-9._-]*\)^\r\{0,1\}$/\1/p' "$work/abp.txt" > "$work/www/domains.txt"
count=$(wc -l < "$work/www/domains.txt")
echo "$count domains"
[ "$count" -gt 100000 ] || { echo "Too few domains: did the list format change?" >&2; exit 1; }

# The converter only reads from a URL: serve the file to this computer only.
python3 -m http.server 18765 --bind 127.0.0.1 --directory "$work/www" >/dev/null 2>&1 &
server=$!
sleep 1

mkdir -p "$out"
(cd "$work/tool" && go run main.go -url http://127.0.0.1:18765/domains.txt \
    -outputname nsfw.dat -categoryName nsfw -outputdir "$out")
ls -lh "$out/nsfw.dat"
