#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
key=$(bash scripts/native-id.sh)
remote=https://github.com/realximanta/relayx.git
ref="refs/heads/native-bundles/$key"
tmp=$(mktemp -d)
trap 'rm -rf "$tmp"' EXIT
git init -q "$tmp/repo"
if ! timeout 120 git -C "$tmp/repo" fetch --quiet --depth=1 "$remote" "$ref"; then
  echo "::error::Trusted native bundle $key unavailable. Run Native dependencies on trusted source; then rerun Fast CI. No source build fallback."
  exit 1
fi
git -C "$tmp/repo" checkout --quiet --detach FETCH_HEAD
archive="$tmp/native-bundle.tar.gz"
shopt -s nullglob
parts=("$tmp/repo"/native-bundle.tar.gz.part-*)
(( ${#parts[@]} > 0 )) || { echo "::error::Native archive parts missing"; exit 1; }
for part in "${parts[@]}"; do
  [[ -f "$part" && ! -L "$part" ]] || exit 1
done
cat "${parts[@]}" > "$archive"
# Only reviewed main or the explicitly authorized bootstrap source commit.
if ! gh attestation verify "$archive" --repo realximanta/relayx --signer-workflow realximanta/relayx/.github/workflows/native-build.yml --source-ref refs/heads/main --deny-self-hosted-runners; then
  gh attestation verify "$archive" --repo realximanta/relayx --signer-workflow realximanta/relayx/.github/workflows/native-build.yml --source-ref refs/heads/fix/m2-auth-ci-optimization --source-digest 90f87d1dbcf750a826857afe669f6b8d92a99c04 --deny-self-hosted-runners
fi
rm -rf native-dist
mkdir native-dist
tar -xzf "$archive" -C native-dist --no-same-owner --no-same-permissions
python3 scripts/verify-native.py native-dist
echo "Reused attested TDLib native bundle $key"
