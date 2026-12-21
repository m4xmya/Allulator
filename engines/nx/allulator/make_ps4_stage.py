#!/usr/bin/env python3
"""Makes the PS4 stage (patch P08): what -Pps4=true adds to engines/nx. Off by default (docs/ALLULATOR_PLAN.md, Q2 and C14).

Elden Native's prepare_ps4.py does the work: it fetches the Daedalus 0.1.0 release and its launcher and SDL sources at their
pinned commits, checks them, and writes a stage of Java, libraries and assets. This script runs it unchanged and then fits the
stage into Allulator:

  - downloads and stage in .deps/ps4 (prepare_ps4.py uses engines/nx/draft)
  - preferences nx_ps4_launcher, drivers in files/nx/ps4/drivers: the app's folders are shared by three engines (P14)
  - the app id com.allulator.app beside Elden Native's two

One APK holds one libc++_shared.so. The PS4 libraries need a newer one than engines/wine's NDK has (std::__hash_memory), so a
PS4 build takes theirs and leaves engines/wine's out (engines/wine/app/build.gradle). check_ps4_apk.py proves that it has every
symbol the other libraries take from it.

The PS4 runtime is prebuilt, and one library is patched by address, so a build made with it is for your own phone: review
the redistribution terms before sharing one (engines/nx/runtime/android/DUAL.md).

    python3 engines/nx/allulator/make_ps4_stage.py
    ./gradlew :app:assembleRelease -Pps4=true
"""
from __future__ import annotations

import sys
from pathlib import Path

NX = Path(__file__).resolve().parents[1]
CACHE = NX.parents[1] / ".deps" / "ps4"
STAGE = CACHE / "dual-stage"            # engines/nx/runtime/android/app/build.gradle reads this path
LIBCXX = "libc++_shared.so"

sys.dont_write_bytecode = True
sys.path.insert(0, str(NX / "runtime" / "android"))
import prepare_ps4 as upstream  # noqa: E402

# (file name, or None for every Java file; old text; new text; how often it must occur, or None for any number)
EDITS = [
    (None, 'getSharedPreferences("ps4_launcher"', 'getSharedPreferences("nx_ps4_launcher"', None),
    ("Launcher.java", 'new File(getFilesDir(), "drivers")', 'new File(getFilesDir(), "nx/ps4/drivers")', 1),
    ("LogExport.java", 'case "dev.eldennative.android":', 'case "com.allulator.app": case "dev.eldennative.android":', 1),
]


def adapt(stage: Path) -> None:
    java = stage / "java" / "dev" / "unchartedg2" / "game"
    for name, old, new, times in EDITS:
        for f in [java / name] if name else sorted(java.glob("*.java")):
            text = f.read_text(encoding="utf-8")
            n = text.count(old)
            if times is not None and n != times:
                raise ValueError(f"{f.name}: {old!r} occurs {n} times, expected {times}. Review the pinned Daedalus source.")
            if n:
                f.write_text(text.replace(old, new), encoding="utf-8", newline="")
    left = [f.name for f in java.glob("*.java")
            if '"ps4_launcher"' in f.read_text(encoding="utf-8") or '"launcher"' in f.read_text(encoding="utf-8")]
    if left:
        raise ValueError(f"unprefixed preferences left in {left}")
    if not (stage / "jniLibs" / "arm64-v8a" / LIBCXX).is_file():
        raise ValueError(f"the Daedalus release has no {LIBCXX}: engines/wine's must stay in the APK then")


def main() -> Path:
    CACHE.mkdir(parents=True, exist_ok=True)
    upstream.CACHE, upstream.STAGE = CACHE, STAGE
    populate = upstream.populate

    def populate_and_adapt(staged, apk):
        populate(staged, apk)
        adapt(staged)

    upstream.populate = populate_and_adapt
    return upstream.stage()


if __name__ == "__main__":
    print(main())
