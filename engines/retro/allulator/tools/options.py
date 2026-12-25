#!/usr/bin/env python3
"""Every setting of a console's core, from the core's own list to assets/retro/options_<console>.json.

The settings pages are in the app's main process, where no core is loaded. So the lists are read from the sources here, once for each
version of a core, and the result is kept in the repository. usage: options.py <clang> <console> <source file> <array name> [clang flags]
"""
import json
import re
import subprocess
import sys
from pathlib import Path

ASSETS = Path(__file__).resolve().parent.parent / "src/main/assets/retro"
TOKEN = re.compile(r'"((?:[^"\\]|\\.)*)"|([{},;])|([A-Za-z_][\w:]*|\d+)|(\S)')


def tokens(text):
    """Strings as ("s", text) with neighbours joined, everything else as itself."""
    out = []
    for m in TOKEN.finditer(text):
        if m.group(1) is not None:
            value = m.group(1).replace('\\"', '"').replace("\\n", "\n").replace("\\\\", "\\")
            if out and isinstance(out[-1], tuple):
                out[-1] = ("s", out[-1][1] + value)
            else:
                out.append(("s", value))
        else:
            out.append(m.group(0))
    return out


def braces(toks, at):
    """The list that opens at toks[at]. @return it, and the place behind it"""
    items, at = [], at + 1
    while toks[at] != "}":
        t = toks[at]
        if t == "{":
            item, at = braces(toks, at)
            items.append(item)
            continue
        if t != ",":
            items.append(t[1] if isinstance(t, tuple) else None)
        at += 1
    return items, at + 1


def table(source, name):
    m = re.search(r"\b" + re.escape(name) + r"\s*\[\s*\]\s*=\s*\{", source)
    if not m:
        sys.exit(f"no table {name}")
    return braces(tokens(source[m.end() - 1:]), 0)[0]


def main():
    clang, console, path, name, *flags = sys.argv[1:]
    run = subprocess.run([clang, "-E", "-P", "-x", "c++", "-std=c++20", "--target=aarch64-linux-android33", *flags, path],
                         capture_output=True, text=True, encoding="utf-8")
    if run.returncode:
        sys.exit(run.stderr[-3000:])
    options = []
    for row in table(run.stdout, name):
        if not isinstance(row, list) or not row or not row[0]:
            continue
        key, title, short, info, info_short, category, values, default = row[:8]
        values = [(v[0], (v[1] if len(v) > 1 else None) or v[0]) for v in values if isinstance(v, list) and v and v[0] is not None]
        if values:
            options.append({"key": key, "title": short or title, "info": info_short or info or "", "group": category or "",
                            "values": [{"value": v, "label": l} for v, l in values], "default": default or values[0][0]})
    if not options:
        sys.exit("no settings found")
    wrong = [o["key"] for o in options if o["default"] not in [v["value"] for v in o["values"]]]
    if wrong:
        sys.exit(f"the usual value is not one of the values: {wrong}")
    ASSETS.mkdir(parents=True, exist_ok=True)
    out = ASSETS / f"options_{console}.json"
    out.write_text(json.dumps(options, indent=1, ensure_ascii=False) + "\n", encoding="utf-8", newline="\n")
    print(f"{out.name}: {len(options)} settings, {sum(len(o['values']) for o in options)} values, groups {sorted({o['group'] for o in options})}")


if __name__ == "__main__":
    main()
