#!/usr/bin/env python3
"""What the built APK must be: one app, not three apps in one package (P40).

  tools/check_apk.py <apk> <aapt2>

- one launcher icon, Allulator's, in one of its six colours
- none of the engines' own home, library, store or VR screens
- nothing another app can open except what is listed here with its reason: the agreement must not have a way around it
- no Steam client files of Valve's, and the licence texts are there
"""
import re
import subprocess
import sys
import zipfile

HOME = "com.allulator.app.MainActivity"
# The home-screen icon in each colour: aliases of HOME, one of them on (LauncherIcon). None goes around the agreement: each one opens HOME.
ICONS = [f"com.allulator.app.Icon{c}" for c in ("Bone", "Orange", "Lime", "Sunset", "Ice", "Red")]

# The engines' own front screens and what only they use. Their code stays in the libraries.
GONE = [
    r"com\.winlator\.cmod\.(MainActivity|BigPictureActivity|OnboardingActivity|XrActivity)",
    r"com\.winlator\.cmod\.core\.ActionsUpdate(Service|Activity)",
    r"com\.winlator\.cmod\.(storage|ui)\..*",
    r"com\.winlator\.cmod\.(stores|steam|gog)\..*",
    r"dev\.nxnative\.android\.(MainActivity|FrontendLaunch|CropActivity|Open|Launch)",
    r"com\.K1rAQu\.Machlator\.(MainActivity|LibraryActivity|AppUpdateReceiver|DownloadService|SteamHostService)",
    r"dev\.(bananative|eldennative)\.android\..*",
]

# Components other apps may reach, each with the permission that guards it, or None.
EXPORTED = {
    HOME: None,
    **{icon: None for icon in ICONS},
    # the system's Files app shows these folders; only the system holds this permission
    "com.winlator.cmod.core.WinlatorFilesProvider": "android.permission.MANAGE_DOCUMENTS",
    "com.K1rAQu.Machlator.SavesDocumentsProvider": "android.permission.MANAGE_DOCUMENTS",
    # androidx: only the shell and the system hold DUMP
    "androidx.profileinstaller.ProfileInstallReceiver": "android.permission.DUMP",
}

TAGS = {"activity", "activity-alias", "service", "receiver", "provider"}


def tree(apk, aapt2):
    """The manifest as (depth, tag, {attribute: value}) in document order."""
    text = subprocess.run([aapt2, "dump", "xmltree", "--file", "AndroidManifest.xml", apk], check=True, capture_output=True, text=True, encoding="utf-8").stdout
    nodes = []
    for line in text.splitlines():
        m = re.match(r"( *)E: ([\w.-]+)", line)
        if m:
            nodes.append((len(m.group(1)), m.group(2), {}))
            continue
        m = re.match(r' *A: (?:\S+/android:|android:)?(\w+)(?:\(0x[0-9a-f]+\))?=(.*)', line)
        if m and nodes:
            value = m.group(2)
            quoted = re.match(r'"(.*?)"(?: \(Raw|$)', value)
            nodes[-1][2][m.group(1)] = quoted.group(1) if quoted else value
    return nodes


def components(nodes):
    """(tag, attributes, has an intent filter, is a launcher icon)"""
    out = []
    for i, (depth, tag, attrs) in enumerate(nodes):
        if tag not in TAGS:
            continue
        inside = []
        for d, t, a in nodes[i + 1:]:
            if d <= depth:
                break
            inside.append((t, a))
        out.append((tag, attrs, any(t == "intent-filter" for t, _ in inside),
                    any(t == "category" and a.get("name") == "android.intent.category.LAUNCHER" for t, a in inside)))
    return out


def true(value):
    return value in ("true", "0xffffffff")


def check_icons(launchers):
    """[launchers]: (tag, attributes) of everything the phone's home screen can show"""
    wrong = []
    names = [a.get("name") for _, a in launchers]
    if sorted(names) != sorted(ICONS):
        wrong.append(f"launcher icons: {names}, wanted {ICONS}")
    for tag, a in launchers:
        if tag != "activity-alias" or a.get("targetActivity") != HOME:
            wrong.append(f"launcher icon {a.get('name')} does not open {HOME}")
    on = [a.get("name") for _, a in launchers if true(a.get("enabled", "true"))]
    if on != ICONS[:1]:
        wrong.append(f"icons that are on after the installation: {on}, wanted {ICONS[:1]}")
    return wrong


def check(apk, aapt2):
    wrong = []
    parts = components(tree(apk, aapt2))
    if not parts:
        return ["no components were read from the manifest"]
    wrong += check_icons([(tag, a) for tag, a, _, launcher in parts if launcher])
    for tag, a, filtered, _ in parts:
        name = a.get("name", "")
        if any(re.fullmatch(p, name) for p in GONE):
            wrong.append(f"{tag} {name} is still in the app")
        # targetSdk 28: a component with an intent filter and no android:exported is exported
        exported = true(a["exported"]) if "exported" in a else filtered
        if exported:
            if name not in EXPORTED:
                wrong.append(f"{tag} {name} can be opened by other apps")
            elif EXPORTED[name] and a.get("permission") != EXPORTED[name]:
                wrong.append(f"{tag} {name} is not guarded by {EXPORTED[name]}")
    with zipfile.ZipFile(apk) as z:
        names = z.namelist()
    steam = [n for n in names if n.startswith("assets/ludashisteam/")]
    if steam:
        wrong.append(f"Valve's Steam client files: {steam}")
    if "assets/legal/index.txt" not in names:
        wrong.append("the licence texts are missing (assets/legal)")
    return wrong


if __name__ == "__main__":
    problems = check(sys.argv[1], sys.argv[2])
    for p in problems:
        print("-", p)
    print("not one app yet" if problems else "one app: OK")
    sys.exit(1 if problems else 0)
