#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
# Include every input to native compilation and packaging, not Android application code.
inputs=(scripts/native.lock scripts/build-tdlib.sh scripts/native-id.sh scripts/verify-native.py .github/workflows/native-build.yml)
if [[ ${1:-} == --manifest ]]; then
  sha256sum "${inputs[@]}"
else
  sha256sum "${inputs[@]}" | sha256sum | cut -d' ' -f1
fi
