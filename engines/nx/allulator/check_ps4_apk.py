#!/usr/bin/env python3
"""Checks an APK built with -Pps4=true (patch P08), against the Daedalus release make_ps4_stage.py cached.

  - every PS4 library is in the APK, byte for byte (the renderer with prepare_ps4.py's overlay edits)
  - the one libc++_shared.so of the APK is the PS4 one, and defines every symbol any library of the APK takes from it
  - no game file came along

    python3 engines/nx/allulator/check_ps4_apk.py app/build/outputs/apk/release/app-release.apk
"""
from __future__ import annotations

import struct
import sys
import zipfile
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
import make_ps4_stage as stage  # noqa: E402

LIB = "lib/arm64-v8a/"
BIONIC = {"__cxa_atexit", "__cxa_finalize", "__cxa_thread_atexit_impl"}


def dynamic_symbols(elf: bytes) -> tuple[set[str], set[str]]:
    """(defined, undefined) names of an ELF64 little-endian library's dynamic symbol table."""
    if elf[:6] != b"\x7fELF\x02\x01":
        raise ValueError("not a 64-bit little-endian ELF file")
    shoff, = struct.unpack_from("<Q", elf, 0x28)
    shentsize, shnum = struct.unpack_from("<HH", elf, 0x3A)
    sections = [struct.unpack_from("<IIQQQQIIQQ", elf, shoff + i * shentsize) for i in range(shnum)]
    defined, undefined = set(), set()
    for _, kind, _, _, offset, size, link, _, _, entry in sections:
        if kind != 11:      # SHT_DYNSYM
            continue
        names = sections[link][4]
        for at in range(offset + entry, offset + size, entry):
            name, _, _, shndx = struct.unpack_from("<IBBH", elf, at)
            start = names + name
            text = elf[start:elf.index(b"\0", start)].decode()
            (defined if shndx else undefined).add(text)
    if not defined and not undefined:
        raise ValueError("no dynamic symbols")
    return defined, undefined


def main(path: str) -> int:
    problems = []
    with zipfile.ZipFile(path) as apk, zipfile.ZipFile(stage.CACHE / "daedalus-0.1.0.apk") as original:
        names = set(apk.namelist())
        libs = [n for n in original.namelist() if n.startswith(LIB) and n.endswith(".so")]
        for full in libs:
            name, data = full[len(LIB):], original.read(full)
            if name in stage.upstream.HOOKS:
                name = "libps4_" + name[3:]
            if name == "libbbgpu.so":
                data = stage.upstream.elden_overlay(data)
            if LIB + name not in names:
                problems.append(f"missing {name}")
            elif apk.read(LIB + name) != data:
                problems.append(f"{name} is not the pinned library (the build changed it)")
        runtime = dynamic_symbols(apk.read(LIB + stage.LIBCXX))[0]
        # C++ names a library takes from another one of the APK (libinnoextract.so from libboost_*.so) are not the runtime's
        others = set()
        for full in names:
            if full.startswith(LIB) and full.endswith(".so") and apk.open(full).read(4) == b"\x7fELF":
                others |= dynamic_symbols(apk.read(full))[0]
        users = resolved = 0
        for full in sorted(n for n in names if n.startswith(LIB) and n.endswith(".so")):
            data = apk.read(full)
            if full == LIB + stage.LIBCXX or not data.startswith(b"\x7fELF") or stage.LIBCXX.encode() + b"\0" not in data:
                continue
            users += 1
            wanted = {s for s in dynamic_symbols(data)[1] if "__ndk1" in s or s.startswith(("__cxa_", "__gxx_"))}
            # "__cxa_*" also has bionic's own (atexit, finalize): only the C++ runtime's count
            missing = {s for s in wanted - runtime if s not in BIONIC and s not in others}
            resolved += len(wanted & runtime)
            if missing:
                problems.append(f"{stage.LIBCXX} lacks {len(missing)} symbols {full[len(LIB):]} needs, e.g. {sorted(missing)[:3]}")
        for f in ("assets/ps4/licenses.txt", "assets/ps4/sources.txt", "assets/translations.json", LIB + "libps4platform.so"):
            if f not in names:
                problems.append(f"missing {f}")
        games = [n for n in names if n.lower().endswith((".pkg", ".nup", ".nsp", "eboot.bin"))]
        if games:
            problems.append(f"game files: {games}")
    for p in problems:
        print("FAIL", p)
    if not problems:
        print(f"OK   {len(libs)} PS4 libraries; {users} libraries take {resolved} symbols from the one {stage.LIBCXX}")
    return 1 if problems else 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1]))
