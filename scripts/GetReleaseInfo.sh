#!/usr/bin/env bash
set -euo pipefail

sha256() {
  if command -v sha256sum >/dev/null 2>&1; then
    sha256sum "$1" | awk '{print $1}'
  else
    shasum -a 256 "$1" | awk '{print $1}'
  fi
}

sha1() {
  if command -v sha1sum >/dev/null 2>&1; then
    sha1sum "$1" | awk '{print $1}'
  else
    shasum -a 1 "$1" | awk '{print $1}'
  fi
}

md5_hash() {
  if command -v md5sum >/dev/null 2>&1; then
    md5sum "$1" | awk '{print $1}'
  else
    md5 -q "$1"
  fi
}

prop() {
  awk -F= -v key="$1" '{
    k = $1
    gsub(/^[[:space:]]+|[[:space:]]+$/, "", k)
    if (k == key) {
      val = substr($0, index($0, "=") + 1)
      sub(/[[:space:]]*#.*$/, "", val)
      gsub(/^[[:space:]]+|[[:space:]]+$/, "", val)
      gsub(/\r$/, "", val)
      print val
      exit
    }
  }' gradle.properties
}

repo="${GITHUB_REPOSITORY:-BrokenDreamStar/Sapling}"
commitid="$(git rev-parse --short=7 HEAD)"
mcversion="$(prop mcVersion)"
gradleVersion="$(prop version)"
defaultBuild="$(prop buildNumber)"
buildnum="${BUILD_NUMBER:-${defaultBuild:-DEV}}"

preVersion="${PRE_RELEASE:-$(prop preVersion)}"
if [ "$preVersion" != "true" ] && [ "$preVersion" != "false" ]; then
  preVersion="false"
fi
make_latest="$([ "$preVersion" = "true" ] && echo "false" || echo "true")"

tagid="${mcversion}-${buildnum}-${commitid}"
jarName="sapling-${mcversion}-${buildnum}.jar"
saplingid="Sapling-${tagid}"
releaseinfo="releaseinfo.md"
discordmes="discordmes.json"

rm -f "$discordmes" "$releaseinfo"

builtJar="leaves-server/build/libs/${jarName}"
if [ ! -f "$builtJar" ]; then
  fallbackJar="leaves-server/build/libs/sapling-${gradleVersion}.jar"
  if [ -f "$fallbackJar" ]; then
    builtJar="$fallbackJar"
  else
    echo "Error: Built jar not found at ${builtJar} (or fallback ${fallbackJar})" >&2
    exit 1
  fi
fi

cp -f "$builtJar" "$jarName"

emit_env() {
  if [ -n "${GITHUB_ENV:-}" ]; then
    cat >> "$GITHUB_ENV"
  else
    cat
  fi
}

emit_env <<EOF
name=$saplingid
tag=$tagid
jar=$jarName
info=$releaseinfo
discordmes=$discordmes
pre=$preVersion
make_latest=$make_latest
EOF

{
  echo "${saplingid} [![download](https://img.shields.io/github/downloads/${repo}/${tagid}/total?color=0)](https://github.com/${repo}/releases/download/${tagid}/${jarName})"
  echo "====="
  echo ""
  if [ "$preVersion" = "true" ]; then
    echo "> This is an early, experimental build. It is only recommended for usage on test servers and should be used with caution."
    echo "> **Backups are mandatory!**"
    echo ""
  fi
  echo "### Commit Message"
} >> "$releaseinfo"

last_tag="$(git describe --tags --abbrev=0 --match "${mcversion}-*" 2>/dev/null || true)"
if [ -n "$last_tag" ] && [ "$(git rev-parse "$last_tag")" != "$(git rev-parse HEAD)" ]; then
  changelog="$(git log --pretty='> [%h] %s' "${last_tag}..HEAD")"
elif [ -n "$last_tag" ]; then
  changelog="$(git log --pretty='> [%h] %s' -n 1 HEAD)"
else
  changelog="$(git log --pretty='> [%h] %s' -n 20 HEAD)"
fi
if [ -z "$changelog" ]; then
  changelog="$(git log --pretty='> [%h] %s' -n 1 HEAD)"
fi

# Escape standalone @tokens (e.g. Java annotations like @DoNotUse) outside inline code
# so GitHub Release notes do not accidentally @mention unrelated GitHub accounts.
changelog="$(printf '%s' "$changelog" | python3 -c '
import re, sys

text = sys.stdin.read()
parts = re.split(r"(`[^`]*`)", text)
pat = re.compile(r"(?<![A-Za-z0-9_`/])(@[A-Za-z0-9_][A-Za-z0-9_-]*)")
out = [p if (len(p) >= 2 and p.startswith("`") and p.endswith("`")) else pat.sub(r"`\1`", p) for p in parts]
sys.stdout.write("".join(out))
')"

printf '%s\n' "$changelog" >> "$releaseinfo"

{
  echo ""
  echo "### Checksum"
  echo "| File | ${jarName} |"
  echo "| ---- | ---- |"
  echo "| MD5 | $(md5_hash "$jarName") |"
  echo "| SHA1 | $(sha1 "$jarName") |"
  echo "| SHA256 | $(sha256 "$jarName") |"
} >> "$releaseinfo"

python3 - "$saplingid" "https://github.com/${repo}/releases/tag/${tagid}" "$changelog" "$discordmes" <<'PY'
import json
import sys

title, url, changelog, out_path = sys.argv[1], sys.argv[2], sys.argv[3], sys.argv[4]
if len(changelog) > 1000:
    changelog = changelog[:997] + "..."

payload = {
    "content": "Sapling New Release",
    "embeds": [
        {
            "title": title,
            "url": url,
            "fields": [
                {
                    "name": "Changelog",
                    "value": changelog or "No changelog entries.",
                    "inline": False,
                }
            ],
        }
    ],
}

with open(out_path, "w", encoding="utf-8") as fh:
    json.dump(payload, fh, ensure_ascii=False)
PY
