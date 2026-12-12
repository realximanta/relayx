#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
key=$(bash scripts/native-id.sh)
image="ghcr.io/realximanta/relayx-tdlib:$key"
tmp=$(mktemp -d)
trap 'rm -rf "$tmp"' EXIT
printf '%s' "${GH_TOKEN:?Set GH_TOKEN with package read access}" | oras login ghcr.io -u "${GITHUB_ACTOR:-realximanta}" --password-stdin
if ! timeout 120 oras pull "$image" --output "$tmp"; then
  echo "::error::Trusted native bundle $key unavailable. Run Native dependencies on a trusted branch; then rerun Fast CI. No source build fallback."
  exit 1
fi
archive="$tmp/native-bundle.tar.gz"
test -f "$archive"
# Only reviewed main or the explicitly authorized, owner-pushed M2 bootstrap branch.
# Remove the bootstrap exception once main has published a replacement native version.
if ! gh attestation verify "$archive" --repo realximanta/relayx --signer-workflow realximanta/relayx/.github/workflows/native-build.yml --source-ref refs/heads/main --deny-self-hosted-runners; then
  gh attestation verify "$archive" --repo realximanta/relayx --signer-workflow realximanta/relayx/.github/workflows/native-build.yml --source-ref refs/heads/fix/m2-auth-ci-optimization --deny-self-hosted-runners
fi
rm -rf native-dist
mkdir native-dist
tar -xzf "$archive" -C native-dist --no-same-owner --no-same-permissions
python3 scripts/verify-native.py native-dist
echo "Reused attested TDLib native bundle $key"
