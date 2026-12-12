"""Verify the packaged JNI payload matches both verified source-build outputs."""
import hashlib
import pathlib
import sys
import zipfile

with zipfile.ZipFile(sys.argv[1]) as apk:
    actual = {name for name in apk.namelist() if name.endswith("/libtdjni.so")}
    expected = {f"lib/{abi}/libtdjni.so" for abi in ("arm64-v8a", "x86_64")}
    if actual != expected:
        sys.exit(f"Unexpected JNI entries {actual}")
    for name in sorted(actual):
        source = pathlib.Path("native-dist/jniLibs", name.removeprefix("lib/"))
        if hashlib.sha256(apk.read(name)).digest() != hashlib.sha256(source.read_bytes()).digest():
            sys.exit(f"JNI checksum mismatch for {name}")
        print(f"Verified {name}")
