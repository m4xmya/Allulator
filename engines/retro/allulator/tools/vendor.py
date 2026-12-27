#!/usr/bin/env python3
"""Puts a console core's sources into engines/retro/: the files its build reads, and nothing else.

The cores' repositories hold several apps, tests, and libraries for other systems, hundreds of megabytes of them. What Allulator needs is
known exactly after one build: ninja wrote down every file it read, and CMake every file it was told of. This copies those, the licence texts beside them and what the core
reads at run time, and writes the pins and the checksum to engines/VENDOR.lock (tools/verify_vendor.py checks them).

  vendor.py <core> <source tree> <finished ninja build> <pins file> [--ninja <ninja>]

The pins file has a line for the repository and one for each of its submodules, and for what else its build fetches (shaderc's DEPS):
"<path> <owner/repo> <commit>", the first with the path ".". What is not on GitHub has its whole address in the second place.
Changes to upstream's files (CHANGED below) stay as they are in the project; their upstream checksums are kept in the lock.
"""
import argparse
import fnmatch
import hashlib
import json
import re
import subprocess
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parents[4]
LOCK = ROOT / "engines" / "VENDOR.lock"

ANDROID = "platforms/android/app/src/main/cpp"
CORES = {
    "swanstation": {
        "name": "SwanStation", "license": "GPL-3.0",
        "also": [], "changed": ["src/common/cd_image.cpp", "src/common/cd_image_bin.cpp"],
        "never": ["src/libretro/version.h"],   # CMake writes it into the sources
    },
    "armsx2": {
        "name": "ARMSX2 3.1", "license": "GPL-3.0",
        # read at run time (system_ps2.zip)
        "also": [r"bin/resources/(GameIndex|RedumpDatabase)\.yaml", r"bin/resources/(shaders|upscale|arcade|fonts)/.*", r"bin/resources-overlay/.*"],
        "changed": [f"{ANDROID}/CMakeLists.txt", "pcsx2/GS/Renderers/Vulkan/VKLibretro.cpp", "pcsx2/GS/Renderers/Vulkan/VKLibretro.h", "pcsx2-libretro/Main.cpp"],
    },
    "ppsspp": {
        "name": "PPSSPP 2.0.2", "license": "GPL-2.0-or-later",
        # read at run time (system_psp.zip)
        "also": [r"assets/(flash0|lang|shaders)/.*", r"assets/(ppge_atlas|font_atlas|asciifont_atlas)\.(zim|meta)", r"assets/[^/]*\.(ini|json|ttf)", r"assets/redump\.csv", r"git-version\.cmake",
                 # the host looks into .chd images with it (allulator/host/CMakeLists.txt)
                 r"ext/libchdr/(CMakeLists\.txt|(include|src|deps|cmake)/.*)"],
        "changed": [],
        "never": ["ext/miniupnp/miniupnpc/LICENSE"],   # a link to the one above it
    },
    "vita3k": {
        "name": "Vita3K", "license": "GPL-2.0-or-later",
        # its Java side: SDL's, and the classes that the library looks for by name. Read at run time (assets/vita): shaders and icons
        "also": [r"external/sdl/android-project/app/src/main/java/.*", r"android/app/src/main/java/org/libsdl/app/.*",
                 r"android/app/src/main/java/org/vita3k/emulator/(NativeLib|data/(EmulatorConfig|InstallCallback|NativeAppInfo|NativeImeState|NativeTrophies|NativeUser))\.kt",
                 r"vita3k/shaders-builtin/.*", r"vita3k/icons/(cross|info|doublearrow|bronze|silver|gold|platinum)\.png"],
        "changed": ["CMakeLists.txt", "external/CMakeLists.txt", "external/ffmpeg/CMakeLists.txt", "vita3k/CMakeLists.txt",
                    "vita3k/app/src/app_init.cpp", "vita3k/android/jni/native_bootstrap.cpp", "vita3k/android/jni/native_drivers.cpp", "vita3k/util/src/android_driver.cpp",
                    "vita3k/renderer/src/renderer.cpp"],
    },
    "mupen64plus-next": {"name": "Mupen64Plus-Next", "license": "GPL-2.0", "also": [], "changed": ["libretro/libretro.c"]},
    # what its CMake fetches is in deps/
    "melonds-ds": {"name": "melonDS DS 1.4.0", "license": "GPL-3.0", "also": [], "changed": ["src/libretro/message/error.cpp"]},
    "azahar": {
        "name": "Azahar 2127.1.1", "license": "GPL-3.0",
        "also": [r"externals/cryptopp/TestPrograms/.*"],   # small programs that CMake tries out, once for each new build folder
        "changed": ["CMakeLists.txt", "CMakeModules/GenerateBuildInfo.cmake", "src/citra_libretro/input/input_factory.cpp", "src/common/error.cpp"],
        "never": ["src/core/hw/default_keys.h"],   # Nintendo's keys
    },
    "dolphin": {
        "name": "Dolphin 2612", "license": "GPL-2.0-or-later",
        # what its version script reads, and what the core reads at run time (system_gc.zip)
        "also": [r"Source/Core/Common/scmrev\.h\.in", r"Data/Sys/.*",
                 # what only a new build folder asks for, and what only a computer without Windows does
                 r"Externals/curl/curl/CMake/CurlTests\.c", r"Externals/libspng/libspng/cmake/libspng\.pc\.in"],
        "changed": ["CMakeLists.txt", "Externals/mGBA/CMakeLists.txt", "Source/Android/jni/CMakeLists.txt", "Source/Core/Core/DSP/DSPCaptureLogger.h", "Source/Core/Core/IOS/IOSC.cpp", "Source/Core/DiscIO/VolumeWad.h", "Source/Core/DolphinLibretro/Boot.cpp"],
    },
    "mgba": {"name": "mGBA 0.11.0", "license": "MPL-2.0", "also": [], "changed": ["CMakeLists.txt", "src/platform/libretro/libretro.c"]},
}
LEGAL = re.compile(r"(licen[cs]e|copying|copyright|notice|authors|credits|patents)", re.I)
NEVER = re.compile(r"(^|/)(\.git[^/]*|\.fetched-[^/]*)(/|$)")


def read_by_build(tree, build, ninja):
    """Lower-case paths below the tree: Windows writes them as it likes."""
    low = tree.as_posix().lower() + "/"
    names = set()
    for args in (["-t", "deps"], ["-t", "inputs", "all"]):
        out = subprocess.run([ninja, "-C", str(build), *args], capture_output=True, text=True, errors="replace").stdout
        names.update(line.strip() for line in out.splitlines())
    # CMake's own files are only in the rule that runs it again
    text = (build / "build.ninja").read_text(encoding="utf-8", errors="replace")
    names.update(m.replace("$:", ":").replace("$ ", " ").strip('"') for m in re.findall(r"(?:[A-Za-z]\$?:)?(?:[^\s$|:]|\$ )+", text))
    names.update(re.findall(re.escape(low) + r'[^\s"$|:;,]+', text.replace("$:", ":").replace("\\", "/").lower()))   # in an option: --version-script=<file>
    used = set()
    for n in names:
        n = n.replace("\\", "/")
        if n.startswith("../"):
            n = (build / n).resolve().as_posix()
        if n.lower().startswith(low):
            used.add(n[len(low):].lower())
    return used


def named_by_cmake(tree, build):
    """What CMake itself needs, compiled or not: every source that a target lists (its file API tells), and every file that its commands
    read (its trace tells). It stops when one is missing."""
    (build / ".cmake/api/v1/query").mkdir(parents=True, exist_ok=True)
    (build / ".cmake/api/v1/query/codemodel-v2").touch()
    cmake = re.search(r"^CMAKE_COMMAND:INTERNAL=(.+)$", (build / "CMakeCache.txt").read_text(encoding="utf-8", errors="replace"), re.M)[1]
    trace = build / "vendor-trace.json"
    subprocess.run([cmake, "--trace-expand", "--trace-format=json-v1", f"--trace-redirect={trace}", str(build)], check=True,
                   stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
    low, names = tree.as_posix().lower() + "/", set()

    def need(path):
        n = path.as_posix().lower()
        if n.startswith(low):
            names.add(n[len(low):])

    source = json.loads(next((build / ".cmake/api/v1/reply").glob("codemodel-v2-*.json")).read_text())["paths"]["source"]
    for t in (build / ".cmake/api/v1/reply").glob("target-*.json"):
        for s in json.loads(t.read_text()).get("sources", []):
            need((Path(source) / s["path"]).resolve())
    seen, folder = set(), tree   # a function in another file reads from the folder of the CMakeLists.txt that called it
    with trace.open(encoding="utf-8", errors="replace") as lines:
        for line in lines:
            c = json.loads(line)
            if c.get("file", "").endswith("CMakeLists.txt"):
                folder = Path(c["file"]).parent
            args = c.get("args") or [""]
            if c.get("cmd", "").lower() not in ("file", "configure_file", "try_compile", "try_run", "execute_process", "include", "math") and not args[0].startswith("CPACK_"):
                continue
            for here, arg in ((h, x) for h in {Path(c["file"]).parent, folder} for a in args for x in a.split(";")):
                if len(arg) > 300 or "\n" in arg or (here, arg) in seen:
                    continue
                seen.add((here, arg))
                try:
                    p = (here / arg).resolve()
                    if p.is_file():
                        need(p)
                    elif p.is_dir() and args[0].upper() in ("COPY", "INSTALL"):
                        for f in p.rglob("*"):
                            need(f)
                except (OSError, ValueError):
                    pass
    trace.unlink()
    return names


def windows_ends(tree):
    """The files that the repository keeps with a line feed and hands out with Windows' line ends (its .gitattributes)."""
    at = tree / ".gitattributes"
    lines = at.read_text(encoding="utf-8").splitlines() if at.is_file() else []
    return [p[0] for p in map(str.split, lines) if len(p) > 1 and "eol=crlf" in p[1:]]


def blob(data):
    return hashlib.sha1(b"blob %d\0" % len(data) + data).hexdigest()


def digest(entries):
    return hashlib.sha256("\n".join(sorted(f"{o} {p}" for p, o in entries.items())).encode()).hexdigest()


def main():
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("core", choices=CORES)
    ap.add_argument("tree", type=Path)
    ap.add_argument("build", type=Path)
    ap.add_argument("pins", type=Path)
    ap.add_argument("--ninja", default="ninja")
    a = ap.parse_args()
    core = CORES[a.core]
    tree, to = a.tree.resolve(), ROOT / "engines" / "retro" / a.core
    used = read_by_build(tree, a.build.resolve(), a.ninja)
    if len(used) < 100:
        sys.exit("vendor: the build tells of no files; is it finished?")
    # Asked with our own versions of the changed files in the tree, which are put back at once
    theirs = {f: (tree / f).read_bytes() for f in core["changed"]}
    try:
        for f in theirs:
            if (to / f).is_file():
                (tree / f).write_bytes((to / f).read_bytes())
        used |= named_by_cmake(tree, a.build.resolve())
    finally:
        for f, data in theirs.items():
            (tree / f).write_bytes(data)
    also = [re.compile(p) for p in core["also"]]

    files = [p.relative_to(tree).as_posix() for p in tree.rglob("*") if p.is_file()]
    files = [f for f in files if not NEVER.search(f) and f not in core.get("never", ())]
    keep = {f for f in files if f.lower() in used or any(p.fullmatch(f) for p in also)}
    # The modules a script of the build imports are beside it, and nothing names them
    scripts = tuple({Path(f).parent.as_posix() + "/" for f in keep if f.endswith(".py")})
    keep |= {f for f in files if f.endswith(".py") and f.startswith(scripts)}
    folders = {d.as_posix() for f in keep for d in Path(f).parents}
    keep |= {f for f in files if LEGAL.search(f.rsplit("/", 1)[-1]) and Path(f).parent.as_posix() in folders}

    ours = {f: (to / f).read_bytes() for f in core["changed"] if (to / f).is_file()}
    for f in to.rglob("*") if to.exists() else ():   # what stays the same is not written again: ninja goes by the files' times
        if f.is_file() and f.relative_to(to).as_posix() not in keep and f.relative_to(to).as_posix() not in core.get("never", ()):
            f.unlink()
    entries, size, changed = {}, 0, {}
    crlf = windows_ends(tree)
    for f in sorted(keep):
        data = (tree / f).read_bytes()
        if any(fnmatch.fnmatch(f.rsplit("/", 1)[-1], p) for p in crlf):
            data = data.replace(b"\r\n", b"\n")
        entries[f] = blob(data)
        size += len(data)
        if f in core["changed"]:
            changed[f] = entries[f]
            data = ours.get(f, data)
        (to / f).parent.mkdir(parents=True, exist_ok=True)
        if not (to / f).is_file() or (to / f).read_bytes() != data:
            (to / f).write_bytes(data)
    for d in sorted((p for p in to.rglob("*") if p.is_dir()), reverse=True):
        if not any(d.iterdir()):
            d.rmdir()

    pins = [line.split() for line in a.pins.read_text().splitlines() if line.strip()]
    top = next(p for p in pins if p[0] == ".")
    subs = {path: {"url": (repo if "://" in repo else f"https://github.com/{repo}") + ".git", "commit": sha} for path, repo, sha in sorted(pins)
            if path != "." and any(f.startswith(path + "/") for f in keep)}
    lock = json.loads(LOCK.read_text())
    lock.setdefault("cores", {})[a.core] = {
        "name": core["name"], "url": f"https://github.com/{top[1]}.git", "commit": top[2], "license": core["license"],
        **({"submodules": subs} if subs else {}), "files": len(entries), "digest": digest(entries), **({"changed": changed} if changed else {}),
    }
    LOCK.write_text(json.dumps(lock, indent=2) + "\n", newline="\n")
    print(f"engines/retro/{a.core}: {len(entries)} of {len(files)} files, {size >> 20} MB")


if __name__ == "__main__":
    main()
