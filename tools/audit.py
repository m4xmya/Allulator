#!/usr/bin/env python3
"""Collision audit: names that two parts of the merged APK would fight over.

One APK has one process namespace, one set of provider authorities, one lib/ folder, one
shared_prefs/ folder, one files/ folder and one resource table. The engines were written
as separate apps, so they reuse names. This script collects those names from every unit
(each engine and the Allulator app) and reports any name found in more than one unit,
plus a few rules that are wrong even inside one unit (hardcoded authorities, engine
self-updaters, more than one Application class).

Known conflicts are listed in tools/audit_allow.json with the patch that removes them.
The audit fails on a conflict that is not listed, and on a listed one that no longer
occurs (so the list shrinks as patches land and never hides a fixed problem coming back).

  tools/audit.py            report, exit 1 on unlisted or stale conflicts
  tools/audit.py --all      also print every name collected per unit
  tools/audit.py --json     machine-readable conflicts
"""
import argparse
import json
import re
import sys
import xml.etree.ElementTree as ET
from collections import defaultdict
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
ALLOW = ROOT / "tools" / "audit_allow.json"
ANDROID = "{http://schemas.android.com/apk/res/android}"

# Each unit: its manifests, code folders, res folders and native build files, relative to ROOT.
UNITS = {
    "app": {
        "package": "com.allulator.app",
        "gradle": ["app/build.gradle.kts"],
        "manifests": ["app/src/main/AndroidManifest.xml"],
        "code": ["app/src/main/java", "core/src/main/java", "shell/src/main/java"],
        "res": ["app/src/main/res", "shell/src/main/res"],
        "cmake": [],
    },
    "wine": {
        "package": "com.winlator.cmod",
        "gradle": ["engines/wine/app/build.gradle"],
        "manifests": ["engines/wine/app/src/main/AndroidManifest.xml"],
        "code": ["engines/wine/app/src/main/java", "engines/wine/allulator/java"],
        "res": ["engines/wine/app/src/main/res"],
        "cmake": ["engines/wine/app/src/main/cpp"],
        "cmake_skip": ["OpenXR-SDK", "tests"],
    },
    "nx": {
        "package": "dev.nxnative.android",
        "gradle": ["engines/nx/runtime/android/app/build.gradle"],
        "manifests": ["engines/nx/runtime/android/app/src/main/AndroidManifest.xml",
                      "engines/nx/runtime/android/app/src/ondevice/AndroidManifest.xml"],
        "code": ["engines/nx/runtime/android/app/src/main/java",
                 "engines/nx/runtime/android/app/src/ondevice/java", "engines/nx/allulator/java"],
        "res": ["engines/nx/runtime/android/app/src/main/res"],
        "cmake": ["engines/nx/runtime/android/app/src/main/cpp", "engines/nx/runtime/android/host"],
    },
    "mac": {
        "package": "com.K1rAQu.Machlator",
        "gradle": ["engines/mac/android-app/build.gradle.kts", "engines/mac/allulator/build.gradle.kts"],
        "manifests": ["engines/mac/android-app/src/main/AndroidManifest.xml"],
        "code": ["engines/mac/android-app/src/main/kotlin", "engines/mac/allulator/kotlin"],
        "res": ["engines/mac/android-app/src/main/res"],
        "cmake": ["engines/mac/android-app/CMakeLists.txt", "engines/mac/allulator/CMakeLists.txt"],
    },
    # The consoles: all of it is Allulator's, and the cores are only libraries (engines/retro/allulator/cores). The PS Vita's brings Java classes too
    "retro": {
        "package": "com.allulator.retro",
        "gradle": ["engines/retro/allulator/build.gradle.kts"],
        "manifests": ["engines/retro/allulator/src/main/AndroidManifest.xml"],
        "code": ["engines/retro/allulator/src/main/kotlin", "engines/retro/allulator/cores/vita/src/main/java",
                 "engines/retro/vita3k/android/app/src/main/java", "engines/retro/vita3k/external/sdl/android-project/app/src/main/java"],
        "res": ["engines/retro/allulator/src/main/res"],
        "cmake": ["engines/retro/allulator/host/CMakeLists.txt"],
    },
}

# The package names of the original apps: an authority or process name built from one of them
# collides with that app when both are installed.
UPSTREAM_IDS = ["com.winlator.cmod", "dev.nxnative.android", "dev.bananative.android",
                "dev.eldennative.android", "com.K1rAQu.Machlator"]


def files(paths, suffixes):
    for p in paths:
        p = ROOT / p
        if p.is_file():
            yield p
        elif p.is_dir():
            for f in p.rglob("*"):
                if f.is_file() and f.suffix in suffixes:
                    yield f


def rel(p):
    return str(p.relative_to(ROOT))


class Names:
    """kind -> name -> unit -> [where]"""

    def __init__(self):
        self.d = defaultdict(lambda: defaultdict(lambda: defaultdict(list)))

    def add(self, kind, name, unit, where):
        self.d[kind][name][unit].append(where)


TOOLS = "{http://schemas.android.com/tools}"
OVERLAY_NODES = {"merge", "merge-only-attributes", "remove", "removeAll"}


def scan_manifests(unit, cfg, out, rules):
    for m in cfg["manifests"]:
        path = ROOT / m
        if not path.is_file():
            continue
        app = ET.parse(path).getroot().find("application")
        if app is None:
            continue
        if app.get(ANDROID + "name"):
            out.add("application-class", "<application android:name>", unit, f"{m}: {app.get(ANDROID + 'name')}")
        procs = {app.get(ANDROID + "process")} if app.get(ANDROID + "process") else set()
        for comp in app:
            # tools:node="merge"/"remove" only edits an element another manifest declares
            if comp.get(TOOLS + "node") in OVERLAY_NODES:
                continue
            tag = comp.tag
            name = comp.get(ANDROID + "name")
            if tag in ("activity", "activity-alias", "service", "receiver", "provider") and name:
                proc = comp.get(ANDROID + "process")
                if proc:
                    procs.add(proc)
                    out.add("process", proc, unit, f"{m}: {tag} {name}")
                fq = cfg["package"] + name if name.startswith(".") else name
                if tag == "provider":
                    for auth in (comp.get(ANDROID + "authorities") or "").split(";"):
                        auth = auth.strip()
                        if not auth:
                            continue
                        norm = auth.replace("${applicationId}", "<applicationId>")
                        out.add("authority", norm, unit, f"{m}: {name}")
                        # one app id for every engine: an engine's authorities are <applicationId>.<engine>.<name> (P13)
                        want = "<applicationId>." if unit == "app" else f"<applicationId>.{unit}."
                        if not norm.startswith(want):
                            rules.append(("hardcoded-authority", f"{unit}: {norm}", f"{m}: {name}"))
                if tag != "activity-alias":
                    out.add("component", fq, unit, f"{m}: {tag}")


# getSharedPreferences("x"), Prefs.open(c, "x") (engines/nx), PreferenceManager default prefs
PREFS_RE = re.compile(r'getSharedPreferences\(\s*"([^"]+)"|Prefs\.open\(\s*\w+\s*,\s*"([^"]+)"')
DEFAULT_PREFS_RE = re.compile(r'getDefaultSharedPreferences\(')
# File(<base>, "<first segment>...") where <base> is one of the app's own folders
DIR_RE = re.compile(r'File\(\s*([\w.]*?(filesDir|getFilesDir\(\)|cacheDir|getCacheDir\(\)|noBackupFilesDir|getNoBackupFilesDir\(\)|'
                    r'getExternalFilesDir\(\s*null\s*\)|externalCacheDir|AppStorage\.root\(\s*\w+\s*\)|root\(\s*c\s*\)|'
                    r'NxDirs\.(?:files|cache|noBackup)\(\s*[\w.]+\s*\)|NxDirs\.external\(\s*[\w.]+\s*,\s*null\s*\)|'
                    r'macFilesDir|macCacheDir|macExternalFilesDir\(\s*null\s*\)))\s*,\s*"([^"]+)"')
# P14: nx and mac keep to their own folder of each app folder (NxDirs, MacDirs). Their code must not use the shared roots itself.
ENGINE_SUB = {"nx": "nx", "mac": "mac"}
SHARED_ROOT_RE = {
    "nx": re.compile(r'(?<!NxDirs\.)\b(getFilesDir|getCacheDir|getNoBackupFilesDir|getExternalFilesDir|getExternalCacheDir|getDataDir)\('),
    # Kotlin: a property read on a receiver (ctx.filesDir). A bare name is most often a local of the same name, so it is left to review.
    "mac": re.compile(r'\.(filesDir|cacheDir|noBackupFilesDir|externalCacheDir|dataDir)\b(?!\s*\()|\bgetExternalFilesDir\('),   # not GameLibrary.dataDir(…)
}
SHARED_ROOT_CLASSES = {"NxDirs.java", "MacDirs.kt"}   # the two classes that make those folders
SHARED_ROOT_OK = "allulator:shared-root-ok"   # a line that means the app's root itself (a guard), not a folder in it
# P14: each engine's SharedPreferences files start with its prefix (Winlator keeps its names)
PREFS_PREFIX = {"nx": "nx_", "mac": "machlator_"}
PROC_LIT_RE = re.compile(r'"(:[A-Za-z0-9_]+)"')
UPDATER_RE = re.compile(r'getPackageInstaller\(|\.packageInstaller\b|ACTION_INSTALL_PACKAGE|application/vnd\.android\.package-archive|"[^"]*\.apk"')
# A file whose updater P13b switched off carries this marker; the rule then skips it.
UPDATER_OFF = "allulator:updater-disabled"
STRING_COMMENT_RE = re.compile(r'^\s*(\*|//|/\*)')


def dir_kind(base, unit=None):
    if "External" in base or "external" in base or "root(" in base:
        kind = "external-files"
    elif "cache" in base.lower():
        kind = "cache"
    elif "noBackup" in base or "NoBackup" in base:
        kind = "no-backup"
    else:
        kind = "files"
    return f"{kind}/{ENGINE_SUB[unit]}" if unit in ENGINE_SUB else kind


def scan_code(unit, cfg, out, rules):
    for f in files(cfg["code"], {".java", ".kt"}):
        text = f.read_text(errors="replace")
        for i, line in enumerate(text.splitlines(), 1):
            if STRING_COMMENT_RE.match(line):
                continue
            where = f"{rel(f)}:{i}"
            for m in PREFS_RE.finditer(line):
                name = m.group(1) or ("nx_" + m.group(2) if unit == "nx" else m.group(2))   # nx's Prefs.open adds NxDirs.PREFS
                out.add("shared-prefs", name, unit, where)
                if unit in PREFS_PREFIX and not name.startswith(PREFS_PREFIX[unit]):
                    rules.append(("prefs-prefix", f"{unit}: {name}", where))
            if unit == "nx" and re.search(r'getSharedPreferences\((?!NxDirs\.PREFS \+)', line):
                rules.append(("prefs-prefix", f"{unit}: {rel(f)}:{i}", where))
            if DEFAULT_PREFS_RE.search(line):
                out.add("shared-prefs", "<default: packageName_preferences>", unit, where)
            for m in DIR_RE.finditer(line):
                seg = m.group(3).strip("/").split("/")[0]
                if seg:
                    out.add("data-folder", f"{dir_kind(m.group(1), unit)}/{seg}", unit, where)
            if unit in SHARED_ROOT_RE and f.name not in SHARED_ROOT_CLASSES and SHARED_ROOT_OK not in line and SHARED_ROOT_RE[unit].search(line):
                rules.append(("engine-shared-root", f"{unit}: {rel(f)}:{i}", where))
            if "process" in line.lower() or "Process" in line:
                for m in PROC_LIT_RE.finditer(line):
                    out.add("process-literal", m.group(1), unit, where)
            if UPDATER_RE.search(line) and unit != "app" and UPDATER_OFF not in text:
                rules.append(("engine-self-updater", f"{unit}: {rel(f)}", where))


VALUE_RE = re.compile(r'<(string|style|color|dimen|plurals|bool|integer|array|string-array|integer-array|attr|declare-styleable)\s+name="([^"]+)"')


def scan_res(unit, cfg, out):
    for r in cfg["res"]:
        base = ROOT / r
        if not base.is_dir():
            continue
        for f in base.rglob("*"):
            if not f.is_file():
                continue
            folder = f.parent.name
            rtype = folder.split("-")[0]
            if rtype == "values":
                for m in VALUE_RE.finditer(f.read_text(errors="replace")):
                    kind = "style" if m.group(1) == "style" else m.group(1)
                    out.add("resource", f"{kind}/{m.group(2)}", unit, rel(f))
            else:
                name = f.name.split(".")[0]
                out.add("resource", f"{rtype}/{name}", unit, rel(f))


RESVALUE_RE = re.compile(r"""resValue\s*\(?\s*['"](\w+)['"]\s*,\s*['"]([\w.]+)['"]""")


def scan_gradle(unit, cfg, out):
    for g in cfg.get("gradle", []):
        f = ROOT / g
        if f.is_file():
            for m in RESVALUE_RE.finditer(f.read_text(errors="replace")):
                out.add("resource", f"{m.group(1)}/{m.group(2)}", unit, f"{g} (resValue)")


ADD_LIB_RE = re.compile(r'add_library\(\s*([A-Za-z0-9_${}.+-]+)\s+(SHARED|MODULE)', re.I)
ADD_EXE_SO_RE = re.compile(r'add_executable\(\s*(lib[A-Za-z0-9_.+-]+\.so)')
OUTPUT_NAME_RE = re.compile(r'set_target_properties\(\s*([A-Za-z0-9_${}-]+)[^)]*OUTPUT_NAME\s+"?([A-Za-z0-9_${}.-]+)"?', re.I | re.S)


def scan_cmake(unit, cfg, out):
    skip = cfg.get("cmake_skip", [])
    for f in files(cfg["cmake"], {".txt"}):
        if f.name != "CMakeLists.txt" or any(s in f.parts for s in skip):
            continue
        text = f.read_text(errors="replace")
        renamed = {m.group(1): m.group(2) for m in OUTPUT_NAME_RE.finditer(text)}
        for m in ADD_LIB_RE.finditer(text):
            target = m.group(1)
            name = renamed.get(target, target)
            out.add("native-lib", f"lib{name}.so", unit, rel(f))
        for m in ADD_EXE_SO_RE.finditer(text):
            out.add("native-lib", m.group(1), unit, rel(f))


def collect():
    out, rules = Names(), []
    for unit, cfg in UNITS.items():
        scan_manifests(unit, cfg, out, rules)
        scan_code(unit, cfg, out, rules)
        scan_res(unit, cfg, out)
        scan_cmake(unit, cfg, out)
        scan_gradle(unit, cfg, out)
    return out, rules


def conflicts(out, rules):
    found = {}
    for kind, names in out.d.items():
        for name, units in names.items():
            if kind == "process-literal":
                # A literal names a process. It clashes when another unit declares or tests the same name.
                declared = set(out.d["process"].get(name, {}).keys()) | set(units.keys())
                if len(declared) > 1:
                    found[f"process-literal {name}"] = {u: w for u, w in units.items()}
            elif kind == "application-class":
                if len(units) > 1:
                    found[f"application-class"] = dict(units)
            elif len(units) > 1:
                found[f"{kind} {name}"] = dict(units)
    for rule, key, where in rules:
        found.setdefault(f"{rule} {key}", {}).setdefault(key.split(":")[0], []).append(where)
    return found


def main():
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("--all", action="store_true")
    ap.add_argument("--json", action="store_true")
    a = ap.parse_args()

    out, rules = collect()
    found = conflicts(out, rules)
    allow = json.loads(ALLOW.read_text()) if ALLOW.is_file() else {}
    unlisted = sorted(k for k in found if k not in allow)
    stale = sorted(k for k in allow if k not in found)

    if a.json:
        print(json.dumps({"conflicts": found, "unlisted": unlisted, "stale": stale}, indent=2))
        return 1 if unlisted or stale else 0

    if a.all:
        for kind, names in sorted(out.d.items()):
            print(f"== {kind}")
            for name, units in sorted(names.items()):
                print(f"  {name}: {', '.join(sorted(units))}")
        print()

    by_patch = defaultdict(list)
    for k in sorted(found):
        by_patch[allow.get(k, "UNLISTED")].append(k)
    for patch in sorted(by_patch):
        print(f"[{patch}]")
        for k in by_patch[patch]:
            units = found[k]
            print(f"  {k}")
            for u in sorted(units):
                w = units[u]
                print(f"      {u}: {w[0]}" + (f" (+{len(w) - 1} more)" if len(w) > 1 else ""))
    for k in stale:
        print(f"[STALE] {k}: listed in tools/audit_allow.json ({allow[k]}) but no longer found; remove it")

    print(f"\n{len(found)} conflicts: {len(found) - len(unlisted)} listed, {len(unlisted)} unlisted; {len(stale)} stale allow-list entries")
    return 1 if unlisted or stale else 0


if __name__ == "__main__":
    sys.exit(main())
