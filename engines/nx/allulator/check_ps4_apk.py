#!/usr/bin/env python3
"""Checks an APK built with -Pps4=true (patch P08), against the Daedalus release make_ps4_stage.py cached.

  - every PS4 library is in the APK, byte for byte (the renderer with prepare_ps4.py's overlay edits)
  - the one libc++_shared.so of the APK defines every symbol the PS4 libraries take from theirs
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
        needed = set()
        libs = [n for n in original.namelist() if n.startswith(LIB) and n.endswith(".so")]
        for full in libs:
            name, data = full[len(LIB):], original.read(full)
            if name == stage.LIBCXX:
                own = dynamic_symbols(data)[0]
                continue
            needed |= dynamic_symbols(data)[1]
            if name in stage.upstream.HOOKS:
                name = "libps4_" + name[3:]
            if name == "libbbgpu.so":
                data = stage.upstream.elden_overlay(data)
            if LIB + name not in names:
                problems.append(f"missing {name}")
            elif apk.read(LIB + name) != data:
                problems.append(f"{name} is not the pinned library (the build changed it)")
        missing = (needed & own) - dynamic_symbols(apk.read(LIB + stage.LIBCXX))[0]
        if missing:
            problems.append(f"{stage.LIBCXX} lacks {len(missing)} symbols, e.g. {sorted(missing)[:3]}")
        for f in ("assets/ps4/licenses.txt", "assets/ps4/sources.txt", "assets/translations.json", LIB + "libps4platform.so"):
            if f not in names:
                problems.append(f"missing {f}")
        games = [n for n in names if n.lower().endswith((".pkg", ".nup", ".nsp", "eboot.bin"))]
        if games:
            problems.append(f"game files: {games}")
    for p in problems:
        print("FAIL", p)
    if not problems:
        print(f"OK   {len(libs) - 1} PS4 libraries, {len(needed & own)} C++ runtime symbols resolved")
    return 1 if problems else 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1]))
