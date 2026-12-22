#!/usr/bin/env bash
set -euo pipefail

aab_path="${1:?usage: verify_aab_metadata.sh app-release.aab}"
test -s "$aab_path"

bundletool_version="1.18.3"
bundletool_sha256="a099cfa1543f55593bc2ed16a70a7c67fe54b1747bb7301f37fdfd6d91028e29"
tmp_dir="$(mktemp -d "${TMPDIR:-/tmp}/daylight-bundletool.XXXXXX")"
trap 'rm -rf "$tmp_dir"' EXIT

bundletool="$tmp_dir/bundletool-all-${bundletool_version}.jar"
manifest="$tmp_dir/base-manifest.xml"
curl --fail --location --retry 3 --retry-delay 2 \
  "https://github.com/google/bundletool/releases/download/${bundletool_version}/bundletool-all-${bundletool_version}.jar" \
  -o "$bundletool"
printf '%s  %s\n' "$bundletool_sha256" "$bundletool" | sha256sum --check -

java -jar "$bundletool" dump manifest --bundle="$aab_path" --module=base > "$manifest"
python3 "$(dirname "${BASH_SOURCE[0]}")/verify_aab_metadata.py" "$manifest"
