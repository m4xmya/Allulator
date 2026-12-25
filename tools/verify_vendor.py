#!/usr/bin/env python3
"""Prove that the vendored engine trees are byte-for-byte the pinned upstream commits.

Each engine in engines/VENDOR.lock has a digest: SHA-256 over the sorted lines
"<mode> <git blob id> <path>" of every file in the upstream commit, with git
submodules expanded into their own pinned commits. Git blob ids hash file
contents, so equal digests mean identical files, modes and paths.

  tools/verify_vendor.py                     check the vendor-import commit (tag) against the lock
  tools/verify_vendor.py --rev <commit>      check another commit of this repo
  tools/verify_vendor.py --upstream          also clone each upstream at its pinned commit and
                                             recompute the lock's digests from the source
  tools/verify_vendor.py --write-lock DIR    (maintainers) rebuild the lock from local clones in DIR

An engine's "merged" list names later upstream releases merged into its tree by hand (engines/PATCHES.md says how).
Their files are not in the import commit; --upstream recomputes their digests from the source too.

The lock's "cores" (engines/retro, the PlayStation, PlayStation 2, PSP and PS Vita cores) came after the import, and only the files their builds need are
here (engines/retro/allulator/tools/vendor.py). Their digest is over the lines "<git blob id> <path>" of those files. Files in "changed" are
Allulator's versions: the digest has the ids that upstream's have. They are checked at HEAD (--cores-rev for another commit or tree), and
--upstream compares every one of them with the pinned upstream commits.

Later patches change files under engines/ on purpose. To see every change made to an
engine since the import: git diff vendor-import HEAD -- engines/<name>
"""
import argparse
import hashlib
import json
import subprocess
import sys
import tempfile
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
LOCK = ROOT / "engines" / "VENDOR.lock"


def git(*args, cwd):
    return subprocess.run(["git", *args], cwd=cwd, check=True, capture_output=True, text=True).stdout


def ls_tree(cwd, treeish):
    """[(mode, type, object id, path)] for every entry of a tree, recursively."""
    out = []
    for line in git("ls-tree", "-r", "-z", "--full-tree", treeish, cwd=cwd).split("\0"):
        if not line:
            continue
        meta, path = line.split("\t", 1)
        mode, kind, oid = meta.split()
        out.append((mode, kind, oid, path))
    return out


def digest(entries):
    lines = sorted(f"{m} {o} {p}" for m, k, o, p in entries)
    return hashlib.sha256("\n".join(lines).encode()).hexdigest(), len(lines)


def upstream_entries(clone, commit, submodules, prefix=""):
    """Entries of an upstream commit with each pinned submodule expanded in place, nested ones too.
    submodules is keyed by the submodule's path from the engine's root."""
    entries = []
    for mode, kind, oid, path in ls_tree(clone, commit):
        full = prefix + path
        if kind == "commit":
            sub = submodules.get(full)
            if sub is None:
                raise SystemExit(f"{clone}: submodule {full} is not pinned in the lock")
            if sub["commit"] != oid:
                raise SystemExit(f"{clone}: submodule {full} is at {oid}, the lock pins {sub['commit']}")
            entries += upstream_entries(Path(sub["clone"]), sub["commit"], submodules, full + "/")
        else:
            entries.append((mode, kind, oid, full))
    return entries


def repo_entries(rev, name):
    return ls_tree(ROOT, f"{rev}:engines/{name}")


def clone_at(url, commit, into):
    subprocess.run(["git", "init", "-q", str(into)], check=True)
    subprocess.run(["git", "-C", str(into), "fetch", "-q", "--depth=1", url, commit], check=True)
    return into


def core_entries(rev, name, core):
    """path -> upstream's blob id, for every file of a core."""
    changed = core.get("changed", {})
    return {path: changed.get(path, oid) for _, _, oid, path in ls_tree(ROOT, f"{rev}:engines/retro/{name}")}


def core_digest(entries):
    return hashlib.sha256("\n".join(sorted(f"{o} {p}" for p, o in entries.items())).encode()).hexdigest()


def core_upstream(core, into):
    """path -> blob id of everything the pinned commits have, without the files themselves."""
    all_files = {}
    for path, pin in {"": core, **core.get("submodules", {})}.items():
        clone = into / (path.replace("/", "_") or "top")
        subprocess.run(["git", "init", "-q", str(clone)], check=True)
        subprocess.run(["git", "-C", str(clone), "fetch", "-q", "--depth=1", "--filter=blob:none", pin["url"], pin["commit"]], check=True)
        all_files.update({f"{path}/{p}" if path else p: oid for _, _, oid, p in ls_tree(clone, pin["commit"])})
    return all_files


def main():
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    # The import is the tag vendor-import, and also the first commit of main. A clone without the tag (a push that
    # carried only branches) checks that commit.
    ap.add_argument("--rev", default=None)
    ap.add_argument("--cores-rev", default="HEAD")
    ap.add_argument("--upstream", action="store_true")
    ap.add_argument("--write-lock", metavar="CLONES_DIR")
    a = ap.parse_args()
    if a.rev is None:
        tag = subprocess.run(["git", "-C", str(ROOT), "rev-parse", "-q", "--verify", "vendor-import^{commit}"],
                             capture_output=True, text=True).stdout.strip()
        root = subprocess.run(["git", "-C", str(ROOT), "rev-list", "--max-parents=0", "HEAD"],
                              capture_output=True, text=True, check=True).stdout.split()
        a.rev = tag or (root[-1] if len(root) == 1 else None)
        if not a.rev:
            sys.exit("verify_vendor: no tag vendor-import and no single first commit; pass --rev")
    lock = json.loads(LOCK.read_text())

    if a.write_lock:
        base = Path(a.write_lock)
        for name, e in lock["engines"].items():
            subs = {p: dict(s, clone=str(base / s["clone_dir"])) for p, s in e.get("submodules", {}).items()}
            e["digest"], e["files"] = digest(upstream_entries(base / e["clone_dir"], e["commit"], subs))
        LOCK.write_text(json.dumps(lock, indent=2) + "\n")
        print(f"wrote {LOCK}")
        return 0

    ok = True
    for name, e in lock["engines"].items():
        d, n = digest(repo_entries(a.rev, name))
        good = d == e["digest"] and n == e["files"]
        ok &= good
        print(f"{'OK  ' if good else 'FAIL'} engines/{name} @ {a.rev}: {n} files, {d[:16]}… (lock {e['files']} files, {e['digest'][:16]}…)")

    for name, e in lock.get("cores", {}).items():
        files = core_entries(a.cores_rev, name, e)
        d = core_digest(files)
        good = d == e["digest"] and len(files) == e["files"]
        ok &= good
        print(f"{'OK  ' if good else 'FAIL'} engines/retro/{name} @ {a.cores_rev}: {len(files)} files, {d[:16]}… (lock {e['files']} files, {e['digest'][:16]}…)")
        if a.upstream:
            with tempfile.TemporaryDirectory() as tmp:
                theirs = core_upstream(e, Path(tmp))
            wrong = [p for p, oid in files.items() if theirs.get(p) != oid]
            ok &= not wrong
            print(f"{'FAIL' if wrong else 'OK  '} upstream {e['url']} @ {e['commit'][:12]}: {len(files) - len(wrong)} of {len(files)} files are its own {wrong[:5] or ''}")

    if a.upstream:
        with tempfile.TemporaryDirectory() as tmp:
            for name, e in lock["engines"].items():
                clone = clone_at(e["url"], e["commit"], Path(tmp) / name)
                subs = {}
                for path, s in e.get("submodules", {}).items():
                    subs[path] = dict(s, clone=str(clone_at(s["url"], s["commit"], Path(tmp) / f"{name}-{path.replace('/', '_')}")))
                d, n = digest(upstream_entries(clone, e["commit"], subs))
                good = d == e["digest"] and n == e["files"]
                ok &= good
                print(f"{'OK  ' if good else 'FAIL'} upstream {e['url']} @ {e['commit'][:12]}: {n} files, {d[:16]}…")
                for i, m in enumerate(e.get("merged", [])):
                    d, n = digest(upstream_entries(clone_at(m["url"], m["commit"], Path(tmp) / f"{name}-merged-{i}"), m["commit"], {}))
                    good = d == m["digest"] and n == m["files"]
                    ok &= good
                    print(f"{'OK  ' if good else 'FAIL'} merged {m['name']} @ {m['commit'][:12]}: {n} files, {d[:16]}…")
    return 0 if ok else 1


if __name__ == "__main__":
    sys.exit(main())
