#!/usr/bin/env python3
"""What the built APK must be: one app, not three apps in one package (P40).

  tools/check_apk.py <apk> <aapt2>

- one launcher icon, Allulator's, in one of its six colours
- none of the engines' own home, library, store or VR screens
- nothing another app can open except what is listed here with its reason: the agreement must not have a way around it
- no Steam client files of Valve's, and the licence texts are there
- every engine is in it, with its libraries and files. An APK built on a PC without the Windows engine is refused here: it looks right and cannot set Windows up
- installed under one of its two names, and nothing in it that Android lets only one app on a phone have: every provider's address and every
  permission of its own begins with that name

  tools/check_apk.py <aapt2> --both <apk> <apk>

- the same for both, and the two can be installed side by side: one of each name, with no address, permission or shared user ID in common
- they are the same app: the same files, and the same bytes in each but for what holds the name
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

# What must be there. P03: Machlator's libraries and Zink. P04-P06, P59: the Switch 2 host (one for all games), the GPU driver loader and its hooks, the real
# packer. P07: Winlator's libraries, its system image and its Wine. P62, P63: the consoles' host and cores, and the files that some of the cores read.
LIBS = """libmachlator libmlr_vkhook libmlr_lsfg libmlr_fsr4lite libmlr_sqlite3 libEGL_mesa libnxhost libnxlaunch libnxpack_decoder
    libnxadreno libnxhook_impl libnxmain_hook libnxpack libpython3.14 libdmsh_xlate liber_dcx libVkLayer_malibridge_compat
    libwinlator libvulkan_renderer libludashix11 libhook_impl libmain_hook libfakeinput libc++_shared
    libalretro libps1core libps2core libpspcore libvitacore libgbcore libdscore libn64core libgccore lib3dscore""".split()
FILES = """pack/python.zip pack/tools.zip drivers/Turnip_Gen8_V39.zip
    imagefs.tar.zst proton-11.0-7-arm64ec.tar.zst graphics_driver/opengl_freedreno.zip pulseaudio-runtime/libc++_shared.so
    retro/system_ps2.zip retro/system_psp.zip retro/system_gc.zip vita/icons/info.png
    retro/options_ps1.json retro/options_ps2.json retro/options_psp.json retro/options_vita.json
    retro/options_gb.json retro/options_ds.json retro/options_n64.json retro/options_gc.json retro/options_3ds.json""".split()

# The two flavors of app/build.gradle.kts
NAMES = ("com.allulator.app", "com.ludashi.benchmark")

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


def owned(nodes):
    """(the name the app is installed under, what only one app on a phone can have)"""
    name = next((a.get("package", "") for _, tag, a in nodes if tag == "manifest"), "")
    out = set()
    for _, tag, a in nodes:
        if tag == "provider":
            out |= {f"provider {x}" for x in a.get("authorities", "").split(";")}
        elif tag in ("permission", "permission-group", "permission-tree"):
            out.add(f"{tag} {a.get('name')}")
        elif tag == "manifest" and a.get("sharedUserId"):
            out.add(f"sharedUserId {a['sharedUserId']}")
    return name, out


def check_names(nodes, allowed=NAMES):
    name, things = owned(nodes)
    wrong = [] if name in allowed else [f"the app is installed as {name!r}, wanted one of {allowed}"]
    if not any(t.startswith("provider ") for t in things):
        wrong.append("no providers were read from the manifest")
    return wrong + [f"{t} does not begin with {name}" for t in sorted(things) if not t.split(" ", 1)[1].startswith(name + ".")]


def check_pair(a, b):
    """[a], [b]: the manifests of the two APKs"""
    (name_a, things_a), (name_b, things_b) = owned(a), owned(b)
    wrong = [] if {name_a, name_b} == set(NAMES) else [f"the two apps are {name_a!r} and {name_b!r}, wanted {NAMES}"]
    wrong += [f"both have the {t}: Android would refuse the second (INSTALL_FAILED_CONFLICTING_PROVIDER and the like)" for t in sorted(things_a & things_b)]
    strip = lambda name, things: {t.replace(name, "*") for t in things}
    if strip(name_a, things_a) != strip(name_b, things_b):
        wrong.append(f"the two apps differ in more than the name: {sorted(strip(name_a, things_a) ^ strip(name_b, things_b))}")
    return wrong


# What the name of the app changes: the manifest, the resource table, the signature, and the one .dex with the app's BuildConfig (its APPLICATION_ID and
# FLAVOR) with the list that Android compiles ahead, which names that .dex by its checksum
OWN = ("AndroidManifest.xml", "resources.arsc", "META-INF/", "assets/dexopt/")


def contents(apk):
    with zipfile.ZipFile(apk) as z:
        return {i.filename: (i.CRC, i.file_size) for i in z.infolist() if not i.filename.startswith(OWN)}


def check_same(a, b, least=1000):
    """[a], [b]: what contents() read from the two APKs"""
    wrong = [f"only {min(len(a), len(b))} files were read"] if min(len(a), len(b)) < least else []
    wrong += [f"only one of the two APKs has {n}" for n in sorted(a.keys() ^ b.keys())]
    other = [n for n in sorted(a.keys() & b.keys()) if a[n] != b[n]]
    code = [n for n in other if re.fullmatch(r"classes\d*\.dex", n)]
    return wrong + [f"{n} is not the same in both APKs" for n in other if n not in code[:1]]


def check_whole(names):
    """[names]: the files in the APK"""
    have = set(names)
    wrong = [f"missing: {n}" for n in [f"lib/arm64-v8a/{x}.so" for x in LIBS] + [f"assets/{x}" for x in FILES] if n not in have]
    return wrong + [f"a Switch 2 host for one game only: {n}" for n in sorted(have) if n.startswith("lib/arm64-v8a/libnxhost_")]


def check(apk, aapt2):
    wrong = []
    nodes = tree(apk, aapt2)
    parts = components(nodes)
    if not parts:
        return ["no components were read from the manifest"]
    wrong += check_names(nodes)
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
    return wrong + check_whole(names)


if __name__ == "__main__":
    if sys.argv[2] == "--both":
        aapt2, apks = sys.argv[1], sys.argv[3:]
        problems = [f"{apk}: {p}" for apk in apks for p in check(apk, aapt2)] + check_pair(*(tree(apk, aapt2) for apk in apks)) + check_same(*map(contents, apks))
    else:
        problems = check(sys.argv[1], sys.argv[2])
    for p in problems:
        print("-", p)
    print("not one app yet" if problems else "one app: OK")
    sys.exit(1 if problems else 0)
