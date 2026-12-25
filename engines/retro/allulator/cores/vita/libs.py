#!/usr/bin/env python3
"""Builds the three libraries that the PS Vita core links and does not carry itself: OpenSSL, curl and zlib, for Android on ARM.

  libs.py <folder> [--ndk <NDK>]

They are made by vcpkg, as Vita3K's makers do it, from the versions that vcpkg pins at the commit that Vita3K pins (vcpkg checks the hash of every
source). What is made is in <folder>/arm64-android: include, lib and share. A second run finds it there and does nothing.
"""
import argparse
import hashlib
import io
import os
import subprocess
import sys
import tarfile
import time
import urllib.request
from pathlib import Path

COMMIT = "77df67cfff9c12ccfdb52284e07c87c75092f723"
SHA256 = "0edebdc4f04b88ec608b1a35bff67132d4686e4059bb06a528c2664a5436937e"
PORTS = ["openssl", "curl[core,openssl]", "zlib"]
HERE = Path(__file__).resolve().parent


def fetch(url):
    for turn in range(5):
        try:
            with urllib.request.urlopen(url, timeout=60) as r:
                return r.read()
        except OSError as e:
            print(f"libs: {e}, again", flush=True)
            time.sleep(5 * (turn + 1))
    sys.exit(f"libs: {url} could not be fetched")


def main():
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("out", type=Path)
    ap.add_argument("--ndk", default=os.environ.get("ANDROID_NDK_HOME"))
    a = ap.parse_args()
    out = a.out.resolve()
    mark, want = out / "arm64-android" / ".made", f"{COMMIT} {' '.join(PORTS)} {hashlib.sha256((HERE / 'triplets/arm64-android.cmake').read_bytes()).hexdigest()[:12]}"
    if mark.is_file() and mark.read_text() == want:
        print("libs: there already")
        return
    if not a.ndk or not Path(a.ndk).is_dir():
        sys.exit("libs: no NDK; give --ndk")
    vcpkg = out / "vcpkg"
    tool = vcpkg / ("vcpkg.exe" if os.name == "nt" else "vcpkg")
    if not tool.is_file():
        data = fetch(f"https://codeload.github.com/microsoft/vcpkg/tar.gz/{COMMIT}")
        if hashlib.sha256(data).hexdigest() != SHA256:
            sys.exit("libs: vcpkg's archive is not the one that is pinned")
        vcpkg.mkdir(parents=True, exist_ok=True)
        with tarfile.open(fileobj=io.BytesIO(data)) as t:
            for m in t.getmembers():
                m.name = m.name.partition("/")[2]
                if m.name:
                    t.extract(m, vcpkg, filter="data")
        boot = ["powershell", "-NoProfile", "-ExecutionPolicy", "Bypass", "-File", str(vcpkg / "scripts/bootstrap.ps1")] if os.name == "nt" else [str(vcpkg / "bootstrap-vcpkg.sh")]
        subprocess.run([*boot, "-disableMetrics"], check=True)
    env = dict(os.environ, ANDROID_NDK_HOME=str(a.ndk), VCPKG_ROOT=str(vcpkg), VCPKG_BINARY_SOURCES="clear")
    # The helpers that run on this machine are only scripts: with this triplet for them too, no compiler for the machine itself is needed
    subprocess.run([str(tool), "install", *PORTS, "--classic", "--disable-metrics", "--triplet=arm64-android", "--host-triplet=arm64-android",
                    f"--overlay-triplets={HERE / 'triplets'}", f"--x-install-root={out}", "--clean-after-build"], check=True, env=env, cwd=vcpkg)
    mark.write_text(want)


if __name__ == "__main__":
    main()
