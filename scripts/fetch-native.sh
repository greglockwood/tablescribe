#!/usr/bin/env bash
# Fetches the upstream sources that build-native.sh builds, at the revisions known to work.
set -euo pipefail
cd "$(dirname "$0")/.."

fetch() {
  local name="$1" commit="$2" url="$3"
  [[ -d "deps/$name" ]] || git clone --filter=blob:none --no-checkout "$url" "deps/$name"
  git -C "deps/$name" checkout --quiet "$commit"
  echo "$name $commit"
}

mkdir -p deps
fetch tinyasr c2e03f26442ab2e4b9e14c3919a85eede2f86d84 https://github.com/dkaraush/tinyasr.git
fetch sherpa-onnx 22dbc2a3728837a5880203d713cdfa122dd39f75 https://github.com/k2-fsa/sherpa-onnx.git
