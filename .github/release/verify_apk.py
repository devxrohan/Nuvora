"""Check defined DEX entry points used by the launcher, JNI and providers."""

import argparse
import hashlib
import re
import subprocess
from pathlib import Path
from tempfile import TemporaryDirectory
from zipfile import ZipFile


REQUIRED = {
    "Lcom/devxrohan/nuvora/MainActivity;": set(),
    "Lcom/devxrohan/nuvora/SplashActivity;": set(),
    "Ldev/devxrohan/cs3engine/android/ExtensionHostApplication;": set(),
    "Lcom/lagradost/cloudstream3/plugins/Plugin;": {("$stable", "I")},
    "Lcom/devxrohan/nuvora/javascript/JavaScriptHost;": {("dispatch", "(Ljava/lang/String;[B)[B")},
    "Lcom/devxrohan/nuvora/javascript/QuickJsRuntime;": {
        ("nativeEvaluate", "([BILcom/devxrohan/nuvora/javascript/JavaScriptHost;)[B"),
    },
    "Lcom/lingjhf/vlc_player/VlcNativeSubtitles;": {("nativeDrawnOnDisplay", "(J)Z")},
    "Lcom/lingjhf/vlc_player/VlcNativeGeometry;": {("nativeSetCropGeometry", "(JLjava/lang/String;)Z")},
    "Lorg/videolan/libvlc/LibVLC;": set(),
    "LtorrServer/TorrServer;": set(),
}


def defined_members(dexdump, dex_file):
    classes = {}
    owner = None
    member = None
    with subprocess.Popen([dexdump, dex_file], stdout=subprocess.PIPE,
                          encoding="utf-8", errors="replace") as dump:
        for line in dump.stdout:
            label, _, value = line.strip().partition(":")
            if label.rstrip() == "Class descriptor":
                owner = value.strip().strip("'")
                member = None
                if owner in REQUIRED:
                    classes[owner] = set()
            elif owner in classes and label.rstrip() == "name":
                member = value.strip().strip("'")
            elif owner in classes and label.rstrip() == "type" and member is not None:
                classes[owner].add((member, value.strip().strip("'")))
                member = None
        if dump.wait():
            raise RuntimeError(f"dexdump failed for {dex_file.name}")
    return classes


def packaged_contents(apk_path):
    with ZipFile(apk_path) as apk:
        hashes = {}
        for entry in apk.infolist():
            if entry.filename in hashes:
                raise ValueError(f"Duplicate APK entry: {entry.filename}")
            with apk.open(entry) as contents:
                hashes[entry.filename] = hashlib.file_digest(contents, "sha256").digest()
        return hashes


def verify_packaged_contents(apk_path, source_path):
    original = packaged_contents(source_path)
    signed = packaged_contents(apk_path)
    if any(signed.get(name) != digest for name, digest in original.items()):
        raise SystemExit(f"APK content changed or missing in {apk_path.name}")
    extras = signed.keys() - original.keys()
    if any(not re.fullmatch(r"META-INF/(?:MANIFEST\.MF|[^/]+\.(?:SF|RSA|DSA|EC))", name) for name in extras):
        raise SystemExit(f"Unexpected APK entries in {apk_path.name}: {sorted(extras)}")
    print(f"Verified {len(original)} unchanged APK entries in {apk_path.name}")


def native_libraries(apk_path):
    with ZipFile(apk_path) as apk:
        return {
            entry.filename: hashlib.sha256(apk.read(entry)).digest()
            for entry in apk.infolist()
            if re.fullmatch(r"lib/[^/]+/[^/]+\.so", entry.filename)
        }


def verify_native_libraries(apk_path, source_path, abi):
    required = {
        "libvlc.so",
        "libvlcjni.so",
        "libvlc_player_geometry.so",
        "libnuvora_quickjs.so",
        "libgojni.so",
        "libc++_shared.so",
        "libandroidx.graphics.path.so",
    }
    expected_abis = {"arm64-v8a", "armeabi-v7a", "x86_64", "x86"} if abi == "universal" else {abi}
    original = native_libraries(source_path)
    signed = native_libraries(apk_path)
    if signed != original:
        raise SystemExit(f"Native library contents changed in {apk_path.name}")
    actual_abis = {name.split("/")[1] for name in signed}
    if actual_abis != expected_abis:
        raise SystemExit(f"Unexpected native ABIs in {apk_path.name}: {sorted(actual_abis)}")
    missing = {
        f"lib/{architecture}/{library}"
        for architecture in expected_abis
        for library in required
    } - signed.keys()
    if missing:
        raise SystemExit(f"Required native libraries missing: {sorted(missing)}")
    print(f"Verified {len(signed)} unchanged native libraries in {apk_path.name}")


def verify(apk_path, dexdump):
    found = {}
    with ZipFile(apk_path) as apk, TemporaryDirectory(prefix="nuvora-dex-") as folder:
        for name in apk.namelist():
            if re.fullmatch(r"classes(?:[0-9]+)?\.dex", name):
                found.update(defined_members(dexdump, Path(apk.extract(name, folder))))

    for owner, members in REQUIRED.items():
        if owner not in found:
            raise SystemExit(f"Required R8 class definition missing: {owner}")
        missing = members - found[owner]
        if missing:
            raise SystemExit(f"Required R8 members missing from {owner}: {sorted(missing)}")
    print(f"Verified {len(REQUIRED)} required DEX classes in {apk_path.name}")


if __name__ == "__main__":
    parser = argparse.ArgumentParser()
    parser.add_argument("apk", type=Path)
    parser.add_argument("--dexdump", type=Path, required=True)
    parser.add_argument("--source", type=Path)
    parser.add_argument("--abi", choices=["arm64-v8a", "armeabi-v7a", "x86_64", "x86", "universal"])
    args = parser.parse_args()
    if (args.source is None) != (args.abi is None):
        parser.error("--source and --abi must be supplied together")
    if args.source is not None:
        verify_packaged_contents(args.apk, args.source)
        verify_native_libraries(args.apk, args.source, args.abi)
    verify(args.apk, args.dexdump)
