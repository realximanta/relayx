"""Check exact native bundle contents, SHA-256, ELF machine and 16 KiB LOAD alignment."""
import hashlib
import pathlib
import re
import struct
import subprocess
import sys

root = pathlib.Path(sys.argv[1] if len(sys.argv) > 1 else "native-dist")
expected = {
    "assets/licenses/TDLib.txt", "assets/licenses/OpenSSL.txt",
    "java/org/drinkless/tdlib/TdApi.java", "java/org/drinkless/tdlib/Client.java",
    "jniLibs/arm64-v8a/libtdjni.so", "jniLibs/x86_64/libtdjni.so",
    "NATIVE-INPUTS", "BUILD-INFO",
}
actual = {p.relative_to(root).as_posix() for p in root.rglob("*") if p.is_file()}
if actual != expected | {"SHA256SUMS"} or any(p.is_symlink() for p in root.rglob("*")):
    sys.exit("Unexpected or missing native files")
manifest = {}
for line in (root / "SHA256SUMS").read_text().splitlines():
    match = re.fullmatch(r"([a-f0-9]{64})  (.+)", line)
    if not match or match[2] in manifest:
        sys.exit("Invalid checksum manifest")
    manifest[match[2]] = match[1]
if set(manifest) != expected:
    sys.exit("Incomplete native checksum manifest")
for name, digest in manifest.items():
    if hashlib.sha256((root / name).read_bytes()).hexdigest() != digest:
        sys.exit(f"Native checksum mismatch: {name}")
if (root / "NATIVE-INPUTS").read_bytes() != subprocess.check_output(["bash", "scripts/native-id.sh", "--manifest"]):
    sys.exit("Native source/toolchain identity mismatch")
lock = dict(line.split("=", 1) for line in pathlib.Path("scripts/native.lock").read_text().splitlines())
info = (root / "BUILD-INFO").read_text().splitlines()
if any(f"{k}={v}" not in info for k, v in lock.items()):
    sys.exit("Native build metadata mismatch")
for abi, machine in (("arm64-v8a", 183), ("x86_64", 62)):
    data = (root / f"jniLibs/{abi}/libtdjni.so").read_bytes()
    if data[:6] != b"\x7fELF\x02\x01" or struct.unpack_from("<HH", data, 16) != (3, machine):
        sys.exit(f"Unexpected ELF architecture: {abi}")
    phoff = struct.unpack_from("<Q", data, 32)[0]
    size, count = struct.unpack_from("<HH", data, 54)
    loads = 0
    for i in range(count):
        kind, _, offset, addr, _, _, _, align = struct.unpack_from("<IIQQQQQQ", data, phoff + i * size)
        if kind == 1:
            loads += 1
            if align < 16384 or (addr - offset) % 16384:
                sys.exit(f"Invalid 16 KiB LOAD alignment: {abi}")
    if not loads:
        sys.exit(f"No loadable ELF segments: {abi}")
    print(f"Verified {abi}: architecture, alignment, SHA-256")
print("Verified exact native bundle and pinned inputs")
