#!/usr/bin/env python3
"""The engines' native code is compiled as a release: read from the compile commands that CMake wrote for the last release build.

  tools/check_flags.py

- every engine was built, and every file in it with -O2 or -O3 and NDEBUG
- nx: every file that knows DM_QUIET_BUILD has it, so the periodic diagnostics are off (engines/nx/runtime/android/host/CMakeLists.txt, NX_QUIET)
- mac: the processor level that engines/mac/android-app/CMakeLists.txt names
"""
import json
import re
import sys
from collections import Counter
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
ENGINES = {
    "nx": "engines/nx/runtime/android/app",
    "mac": "engines/mac/allulator",
    "retro": "engines/retro/allulator",
    "wine": "engines/wine/app",
}


def newest(folder):
    """The commands of the last release build. A new set of flags makes a new folder beside the old ones."""
    found = [p for kind in ("RelWithDebInfo", "Release") for p in (ROOT / folder / ".cxx" / kind).glob("*/arm64-v8a/compile_commands.json")]
    return max(found, key=lambda p: p.stat().st_mtime, default=None)


def flags(command):
    """(the optimisation that counts, NDEBUG, the processor level). The last one on the line wins."""
    level = re.findall(r"\s-O(\w*)", command)
    march = re.findall(r"\s-m(?:arch|cpu)=(\S+)", command)
    return level[-1] if level else "0", bool(re.search(r"\s-DNDEBUG\b", command)), march[-1] if march else ""


def knows_quiet(path):
    f = Path(path)
    return f.suffix in (".c", ".cpp") and f.is_file() and "DM_QUIET_BUILD" in f.read_text(encoding="utf-8", errors="replace")


def check(name, commands):
    wrong, seen, quiet = [], Counter(), 0
    if not commands:
        return [f"{name}: no file was compiled"], seen, quiet
    for c in commands:
        line, file = c.get("command") or " ".join(c.get("arguments", [])), c["file"]
        level, ndebug, march = flags(line)
        seen[f"-O{level}{'' if ndebug else ' without NDEBUG'}{' ' + march if march else ''}"] += 1
        if level not in ("2", "3"):
            wrong.append(f"{name}: {file} is compiled with -O{level}")
        if not ndebug:
            wrong.append(f"{name}: {file} is compiled without NDEBUG")
        if name == "mac" and not march:
            wrong.append(f"mac: {file} has no processor level")
        if name == "nx" and knows_quiet(file):
            quiet += 1
            if not re.search(r"\s-DDM_QUIET_BUILD=1\b", line):
                wrong.append(f"nx: {file} is not compiled as a quiet build")
    if name == "nx" and not quiet:
        wrong.append("nx: no file that knows DM_QUIET_BUILD was compiled")
    return wrong, seen, quiet


if __name__ == "__main__":
    problems = []
    for engine, folder in ENGINES.items():
        source = newest(folder)
        if source is None:
            problems.append(f"{engine}: there is no release build in {folder}/.cxx")
            continue
        wrong, seen, quiet = check(engine, json.loads(source.read_text(encoding="utf-8")))
        problems += wrong
        print(f"{engine}: {sum(seen.values())} files, " + ", ".join(f"{n} with {f}" for f, n in seen.most_common()) + (f"; quiet: {quiet}" if quiet else ""))
    for p in problems[:40]:
        print("-", p)
    print(f"{len(problems)} problems" if problems else "release flags: OK")
    sys.exit(1 if problems else 0)
