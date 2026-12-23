#!/usr/bin/env python3
"""Makes engines/nx's packer stage on Linux (patch P05): what -PnxPackEngine=native puts in the APK.

Elden Native makes this stage with build-standalone.py, on Windows only. This script does the same steps on Linux. It
reads every pin (hashes, the MaliBridge revision) from that file, so build-standalone.py stays the one place they are
written:

  stage/lib/       libpython3.14, libnxpack, libzbicdec, libcra, libdmsh_xlate and libSPIRV-Tools-shared from the
                   Banana Native r0.4.0-preview release; liber_dcx.so built from engines/nx/decoder (Rust);
                   libVkLayer_malibridge_compat.so built from MaliBridge with Elden's changes
  stage/python/    the Python home of that release (its assets/pack/python.zip)
  stage/turnip-assets/   APK assets: drivers/ (the two Turnip archives), MaliBridge-source.zip, lsfg/libthorflow_skel.so

The Turnip archives and libthorflow_skel.so have no download of their own. Elden Native's v0.30 release APK carries
them, and each is checked against build-standalone.py's SHA-256 before it is used.

    python3 engines/nx/allulator/make_stage.py [--out DIR] [--cache DIR]

Needs: an Android SDK (ANDROID_HOME or local.properties) with NDK 28.2.13676358 and CMake 3.22.1; cargo with the
aarch64-linux-android target; git. A stage that is complete for the same inputs is left as it is.
"""
from __future__ import annotations

import argparse
import hashlib
import io
import json
import os
import re
import shutil
import subprocess
import sys
import urllib.request
import zipfile
from pathlib import Path

NX = Path(__file__).resolve().parents[1]           # engines/nx
REPO = NX.parents[1]
STANDALONE = NX / "build-standalone.py"
NDK_VERSION = "28.2.13676358"                       # engines/nx/runtime/android/app/build.gradle ndkVersion
CMAKE_VERSION = "3.22.1"

BANANA_URL = "https://git.eden-emu.dev/Wick3dPhant0m/BananaNative/releases/download/r0.4.0-preview/banana-native-0.4.0-preview.apk"
ELDEN_URL = "https://github.com/0xm3trix/elden-native/releases/download/v0.30/Elden-Native.apk"
ELDEN_SHA256 = "086a88f08867a821d6475327a1258885ca9895d1dd0e2a92af4145e48fb54d45"   # the v0.30 release, 2026-12-21
MALIBRIDGE_GIT = "https://github.com/ASEbrahim/MaliBridge.git"
LAYER = "VkLayer_malibridge_compat"
PACK_LIBS = ("python3.14", "nxpack", "zbicdec", "cra", "dmsh_xlate", "SPIRV-Tools-shared")


def pins() -> dict:
    text = STANDALONE.read_text(encoding="utf-8")

    def one(pattern: str) -> str:
        m = re.search(pattern, text)
        if not m:
            sys.exit(f"make_stage: {STANDALONE.name} no longer matches {pattern!r}")
        return m.group(1)

    drivers = dict(re.findall(r'"(Turnip[\w.-]*\.zip)": "([0-9a-f]{64})"', text))
    if len(drivers) != 2:
        sys.exit(f"make_stage: expected two Turnip archives in {STANDALONE.name}, found {drivers}")
    return {
        "banana": one(r'hexdigest\(\) != "([0-9a-f]{64})":\n    raise ValueError\("Expected the same Banana'),
        "drivers": drivers,
        "skel": one(r'skel\.read_bytes\(\)\)\.hexdigest\(\) != "([0-9a-f]{64})"'),
        "malibridge": one(r'revision = "([0-9a-f]{40})"'),
    }


def sha256(data: bytes) -> str:
    return hashlib.sha256(data).hexdigest()


def fetch(url: str, digest: str, cache: Path) -> Path:
    path = cache / url.rsplit("/", 1)[1]
    if path.is_file() and sha256(path.read_bytes()) == digest:
        return path
    cache.mkdir(parents=True, exist_ok=True)
    print(f">> downloading {url}", flush=True)
    part = path.with_suffix(path.suffix + ".part")
    req = urllib.request.Request(url, headers={"User-Agent": "allulator-build"})
    with urllib.request.urlopen(req, timeout=300) as r, open(part, "wb") as f:
        shutil.copyfileobj(r, f, 1 << 20)
    if sha256(part.read_bytes()) != digest:
        part.unlink()
        sys.exit(f"make_stage: {url} does not match its SHA-256 {digest}; nothing was kept")
    part.replace(path)
    return path


def sdk_dir() -> Path:
    env = os.environ.get("ANDROID_HOME") or os.environ.get("ANDROID_SDK_ROOT")
    if env:
        return Path(env)
    props = REPO / "local.properties"
    if props.is_file():
        m = re.search(r"(?m)^sdk\.dir=(.+)$", props.read_text())
        if m:
            return Path(m.group(1).strip())
    sys.exit("make_stage: no Android SDK (set ANDROID_HOME or write sdk.dir= into local.properties)")


def run(cmd, **kw):
    print(">> " + " ".join(map(str, cmd)), flush=True)
    subprocess.run([str(c) for c in cmd], check=True, **kw)


def build_decoder(libs: Path, work: Path, ndk: Path) -> None:
    """build-standalone.py: cargo build of decoder/ for aarch64-linux-android, linked with the NDK, 16 KB pages."""
    env = dict(os.environ,
               CARGO_TARGET_AARCH64_LINUX_ANDROID_LINKER=str(ndk / "toolchains/llvm/prebuilt/linux-x86_64/bin/aarch64-linux-android33-clang"),
               RUSTFLAGS="-C link-arg=-Wl,-z,max-page-size=16384",
               CARGO_TARGET_DIR=str(work / "decoder-target"))
    run(["cargo", "build", "--locked", "--release", "--target", "aarch64-linux-android",
         "--manifest-path", NX / "decoder/Cargo.toml"], env=env)
    shutil.copyfile(work / "decoder-target/aarch64-linux-android/release/liber_dcx.so", libs / "liber_dcx.so")


def build_malibridge(revision: str, libs: Path, assets: Path, work: Path, sdk: Path, ndk: Path) -> None:
    """build-standalone.py: MaliBridge at its revision, renamed and with Elden's device-layer adapter appended. The
    adapted source goes into the APK beside the layer (assets/MaliBridge-source.zip)."""
    repo = work / "MaliBridge"
    if not (repo / ".git").is_dir():
        run(["git", "init", "-q", repo])
    git = ["git", "-C", repo]
    if subprocess.run([*map(str, git), "cat-file", "-e", revision], stderr=subprocess.DEVNULL).returncode:
        run([*git, "fetch", "-q", "--depth=1", MALIBRIDGE_GIT, revision])
    upstream = work / f"mb-{revision}.zip"
    run([*git, "archive", "--format=zip", "-o", upstream, revision])
    source = work / f"mb-{revision}"
    adapter = (NX / "runtime/android/mali/device-layer.inc").read_bytes()
    with zipfile.ZipFile(upstream) as z, zipfile.ZipFile(assets / "MaliBridge-source.zip", "w") as packaged:
        for entry in z.infolist():
            if entry.is_dir():
                continue
            data = z.read(entry)
            if entry.filename == "layer/layer.cpp":
                data = data.replace(b"VK_LAYER_MALIBRIDGE_compat", b"VK_LAYER_ELDEN_compat")
                data = data.replace(b"MaliBridge Compatibility & Feature Emulation Layer for Arm Mali",
                                    b"Elden Native Android compatibility layer (modified)")
                data += b"\n" + adapter
            target = source / entry.filename
            if not target.is_file() or target.read_bytes() != data:
                target.parent.mkdir(parents=True, exist_ok=True)
                target.write_bytes(data)
            packaged.writestr(entry, data)
    cmake = sdk / "cmake" / CMAKE_VERSION / "bin"
    build = work / f"mb-build-{revision[:8]}"
    run([cmake / "cmake", "-S", source, "-B", build, "-G", "Ninja", f"-DCMAKE_MAKE_PROGRAM={cmake / 'ninja'}",
         f"-DCMAKE_TOOLCHAIN_FILE={ndk / 'build/cmake/android.toolchain.cmake'}", "-DANDROID_ABI=arm64-v8a",
         "-DANDROID_PLATFORM=android-29", "-DANDROID_STL=c++_static", "-DCMAKE_BUILD_TYPE=Release"])
    run([cmake / "cmake", "--build", build, "--target", LAYER, "-j", str(os.cpu_count() or 4)])
    shutil.copyfile(build / f"lib{LAYER}.so", libs / f"lib{LAYER}.so")


def main() -> int:
    ap = argparse.ArgumentParser(description=__doc__.split("\n\n")[0])
    ap.add_argument("--out", type=Path, default=REPO / "build" / "nx-stage")
    ap.add_argument("--cache", type=Path, default=REPO / ".deps" / "nx")
    a = ap.parse_args()
    p = pins()
    inputs = sha256(json.dumps({**p, "script": sha256(Path(__file__).read_bytes()),
                                "decoder": sha256(b"".join(f.read_bytes() for f in sorted((NX / "decoder").rglob("*"))
                                                           if f.is_file() and "target" not in f.parts)),
                                "adapter": sha256((NX / "runtime/android/mali/device-layer.inc").read_bytes()),
                                "ndk": NDK_VERSION}, sort_keys=True).encode())
    done = a.out / ".complete"
    if done.is_file() and done.read_text().strip() == inputs:
        print(f"{a.out}: complete for these inputs, left as it is")
        return 0

    sdk = sdk_dir()
    ndk = sdk / "ndk" / NDK_VERSION
    if not ndk.is_dir():
        sys.exit(f"make_stage: NDK {NDK_VERSION} is not installed in {sdk}")
    shutil.rmtree(a.out, ignore_errors=True)
    libs, assets = a.out / "lib", a.out / "turnip-assets"
    for d in (libs, assets / "drivers", assets / "lsfg"):
        d.mkdir(parents=True)
    work = a.cache / "work"
    work.mkdir(parents=True, exist_ok=True)

    # The packer's native side and its Python home, from the Banana Native release that is merged into runtime/ (P59).
    with zipfile.ZipFile(fetch(BANANA_URL, p["banana"], a.cache)) as z:
        for lib in PACK_LIBS:
            (libs / f"lib{lib}.so").write_bytes(z.read(f"lib/arm64-v8a/lib{lib}.so"))
        with zipfile.ZipFile(io.BytesIO(z.read("assets/pack/python.zip"))) as home:
            home.extractall(a.out / "python")

    # The bundled drivers and the LSFG Hexagon library, out of Elden Native's release, each checked against its pin.
    with zipfile.ZipFile(fetch(ELDEN_URL, ELDEN_SHA256, a.cache)) as z:
        for name, digest in p["drivers"].items():
            data = z.read(f"assets/drivers/{name}")
            if sha256(data) != digest:
                sys.exit(f"make_stage: {name} in {ELDEN_URL} is not the one build-standalone.py names")
            (assets / "drivers" / name).write_bytes(data)
        data = z.read("assets/lsfg/libthorflow_skel.so")
        if sha256(data) != p["skel"]:
            sys.exit(f"make_stage: libthorflow_skel.so in {ELDEN_URL} is not the one build-standalone.py names")
        (assets / "lsfg" / "libthorflow_skel.so").write_bytes(data)

    build_decoder(libs, work, ndk)
    build_malibridge(p["malibridge"], libs, assets, work, sdk, ndk)
    done.write_text(inputs + "\n")
    print(f"{a.out}: " + ", ".join(sorted(f.name for f in libs.iterdir())))
    return 0


if __name__ == "__main__":
    sys.exit(main())
