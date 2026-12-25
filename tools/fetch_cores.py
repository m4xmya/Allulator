#!/usr/bin/env python3
"""Takes the consoles' cores that the other jobs of the same run on GitHub build (.github/workflows/build.yml), as soon as each one is there.

fetch_cores.py <run id> <folder>    ->  <folder>/<core>/arm64-v8a/lib<core>core.so

It ends with an error when one of those jobs fails, or when they take longer than --minutes. Needs gh, GH_TOKEN and GH_REPO.
"""
import argparse
import json
import re
import subprocess
import sys
import time
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent


def cores():
    """The one list of them is settings.gradle.kts's."""
    line = re.search(r"for \(core in listOf\(([^)]*)\)\)", (ROOT / "settings.gradle.kts").read_text(encoding="utf-8"))[1]
    return re.findall(r'"(\w+)"', line)


def gh(*args):
    r = subprocess.run(["gh", *args], capture_output=True, text=True)
    return r.stdout if r.returncode == 0 else None   # a hiccup of the net: asked again


def fetch(run, folder, minutes=90, pause=10):
    missing, end = cores(), time.monotonic() + minutes * 60
    while True:
        there = json.loads(gh("api", f"repos/{{owner}}/{{repo}}/actions/runs/{run}/artifacts?per_page=100") or "{}").get("artifacts", [])
        names = {a["name"] for a in there if not a["expired"]}
        for core in [c for c in missing if f"core-{c}" in names]:
            so = folder / core / "arm64-v8a" / f"lib{core}core.so"
            gh("run", "download", str(run), "-n", f"core-{core}", "-D", str(folder / core))
            if so.is_file():
                missing.remove(core)
                print(f"{core}: {so.stat().st_size // 1024} KB", flush=True)
        if not missing:
            return 0
        jobs = json.loads(gh("run", "view", str(run), "--json", "jobs") or "{}").get("jobs", [])
        failed = [c for c in missing for j in jobs if j["name"] == f"Core {c}" and j["conclusion"] not in ("", None, "success")]
        if failed:
            sys.exit(f"fetch_cores: not built: {', '.join(failed)}")
        if time.monotonic() > end:
            sys.exit(f"fetch_cores: still missing after {minutes} minutes: {', '.join(missing)}")
        time.sleep(pause)


if __name__ == "__main__":
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("run")
    ap.add_argument("folder", type=Path)
    ap.add_argument("--minutes", type=int, default=90)
    a = ap.parse_args()
    sys.exit(fetch(a.run, a.folder, a.minutes))
