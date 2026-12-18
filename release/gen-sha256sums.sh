#!/usr/bin/env bash
# Membuat SHA256SUMS.txt untuk semua .apk / .zip di sebuah folder aset rilis.
# Pemakaian: ./release/gen-sha256sums.sh <folder-aset-rilis>
# Salin hash hasilnya ke field "sha256" di release/manifest.json.
set -euo pipefail
dir="${1:?pemakaian: gen-sha256sums.sh <folder-aset-rilis>}"
cd "$dir"
shopt -s nullglob
files=(*.apk *.zip)
if [ ${#files[@]} -eq 0 ]; then
  echo "Tidak ada .apk/.zip di $dir" >&2
  exit 1
fi
sha256sum -- "${files[@]}" > SHA256SUMS.txt
cat SHA256SUMS.txt
