#!/usr/bin/env bash
# Ubuntu x86_64, Android SDK with the packages named in native.lock.
set -euo pipefail
root=$(cd "$(dirname "$0")/.." && pwd)
source "$root/scripts/native.lock"
export ANDROID_NDK_ROOT="${ANDROID_HOME:?Set ANDROID_HOME}/ndk/$NDK"
export PATH="$ANDROID_HOME/cmake/$CMAKE/bin:$ANDROID_NDK_ROOT/toolchains/llvm/prebuilt/linux-x86_64/bin:$PATH"
jobs=${NATIVE_JOBS:-2}
out="$root/native-dist"
mkdir -p "$root/.native-work"
work=$(mktemp -d "$root/.native-work/build.XXXXXX")
trap 'rm -rf "$work"' EXIT
cd "$work"

checkout() {
  git init -q "$1"
  git -C "$1" fetch --quiet --depth=1 "$2" "$3"
  git -C "$1" checkout -q --detach FETCH_HEAD
  test "$(git -C "$1" rev-parse HEAD)" = "$3"
}
checkout td https://github.com/tdlib/td.git "$TD_REV"
checkout openssl https://github.com/openssl/openssl.git "$OPENSSL_REV"
SOURCE_DATE_EPOCH=$(git -C td show -s --format=%ct HEAD)
export SOURCE_DATE_EPOCH LC_ALL=C TZ=UTC
src="$work/td/example/android"
stage="$work/dist"
java=java/org/drinkless/tdlib
mkdir -p "$stage/$java" "$stage/assets/licenses"
cp td/LICENSE_1_0.txt "$stage/assets/licenses/TDLib.txt"
cp openssl/LICENSE.txt "$stage/assets/licenses/OpenSSL.txt"

cmake -S "$src" -B host -G Ninja -DTD_GENERATE_SOURCE_FILES=ON -DTD_GIT_COMMIT_HASH="$TD_REV"
cmake --build host --parallel "$jobs"
cmake --build host --parallel "$jobs" --target tl_generate_java
cp "$src/org/drinkless/tdlib/TdApi.java" "td/example/$java/Client.java" "$stage/$java/"
for abi in arm64-v8a x86_64; do
  target=android-arm64
  machine=AArch64
  if [[ $abi == x86_64 ]]; then
    target=android-x86_64
    machine='Advanced Micro Devices X86-64'
  fi
  prefix="$work/crypto-$abi"
  mkdir "openssl-$abi"
  (
    cd "openssl-$abi"
    ../openssl/Configure "$target" no-shared no-tests no-module no-docs \
      -U__ANDROID_API__ -D__ANDROID_API__=26 --libdir=lib --prefix=/usr/local --openssldir=/etc/ssl
    make -j"$jobs" build_libs
    make DESTDIR="$prefix" install_dev
  )
  cmake -S "$src" -B "build-$abi" -G Ninja \
    -DCMAKE_TOOLCHAIN_FILE="$ANDROID_NDK_ROOT/build/cmake/android.toolchain.cmake" \
    -DANDROID_ABI="$abi" -DANDROID_PLATFORM=android-26 -DANDROID_STL=c++_static \
    -DCMAKE_C_FLAGS="-ffile-prefix-map=$work=/src -ffile-prefix-map=$ANDROID_NDK_ROOT=/ndk" \
    -DCMAKE_CXX_FLAGS="-ffile-prefix-map=$work=/src -ffile-prefix-map=$ANDROID_NDK_ROOT=/ndk" \
    -DOPENSSL_ROOT_DIR="$prefix/usr/local" -DTD_GIT_COMMIT_HASH="$TD_REV" -DCMAKE_BUILD_TYPE=Release
  cmake --build "build-$abi" --target tdjni --parallel "$jobs"
  so="build-$abi/libtdjni.so"
  if LC_ALL=C grep -aFq -e "$work/" -e "$ANDROID_NDK_ROOT/" "$so"; then
    echo "Unexpected host build path in $abi JNI binary" >&2
    exit 1
  fi
  llvm-readelf -h "$so" | grep -F "$machine"
  mkdir -p "$stage/jniLibs/$abi"
  cp "$so" "$stage/jniLibs/$abi/"
  rm -rf "build-$abi"
done
(cd "$stage" && find assets java jniLibs -type f -print0 | sort -z | xargs -0 sha256sum > SHA256SUMS)
mkdir -p "$out"
cp -r "$stage/." "$out/"
(cd "$out" && sha256sum -c SHA256SUMS)
