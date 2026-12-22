#!/usr/bin/env bash
set -euo pipefail

root="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
source_dir="$(mktemp -d "${TMPDIR:-/tmp}/daylight-globe-source.XXXXXX")"
trap 'rm -rf "$source_dir"' EXIT

download() {
  local url="$1"
  local name="$2"
  curl --fail --location --retry 3 --retry-delay 2 "$url" -o "$source_dir/$name"
}

download \
  "https://assets.science.nasa.gov/content/dam/science/esd/eo/images/bmng/bmng-topography-bathymetry/january/world.topo.bathy.200401.3x5400x2700.jpg" \
  "nasa-blue-marble-2004-01.jpg"
download \
  "https://assets.science.nasa.gov/content/dam/science/esd/eo/images/imagerecords/144000/144898/BlackMarble_2016_01deg.jpg" \
  "nasa-black-marble-2016.jpg"
download \
  "https://www.ngdc.noaa.gov/mgg/global/relief/ETOPO2022/data/60s/60s_surface_elev_gtif/ETOPO_2022_v1_60s_N90W180_surface.tif" \
  "etopo-2022-60s-surface.tif"

for name in ne_110m_land ne_110m_lakes ne_110m_admin_0_boundary_lines_land; do
  download \
    "https://raw.githubusercontent.com/nvkelso/natural-earth-vector/v5.1.2/geojson/${name}.geojson" \
    "${name}.geojson"
done

(cd "$source_dir" && sha256sum --check "$root/tools/globe-assets.sha256")

python_bin="${PYTHON_BIN:-python3}"
"$python_bin" "$root/tools/generate_globe_textures.py" \
  --day "$source_dir/nasa-blue-marble-2004-01.jpg" \
  --night "$source_dir/nasa-black-marble-2016.jpg" \
  --etopo "$source_dir/etopo-2022-60s-surface.tif" \
  --output-dir "$root/app/src/main/res/raw"

ruby "$root/tools/generate_world_geo.rb" \
  "$source_dir/ne_110m_land.geojson" \
  "$source_dir/ne_110m_lakes.geojson" \
  "$source_dir/ne_110m_admin_0_boundary_lines_land.geojson" \
  "$root/app/src/main/res/raw/world_geo_v1.bin"

(cd "$root/app/src/main/res/raw" && sha256sum --check "$root/tools/globe-generated-assets.sha256")
