#!/usr/bin/env python3
"""Checks of tools/audit.py itself: it finds the conflicts the plan names and none of its known false alarms."""
import importlib.util
import json
import sys
import unittest
from pathlib import Path

HERE = Path(__file__).resolve().parent
spec = importlib.util.spec_from_file_location("audit", HERE / "audit.py")
audit = importlib.util.module_from_spec(spec)
spec.loader.exec_module(audit)


class AuditTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        out, rules = audit.collect()
        cls.out = out
        cls.found = audit.conflicts(out, rules)

    def test_allow_list_matches(self):
        allow = json.loads((HERE / "audit_allow.json").read_text())
        self.assertEqual(sorted(self.found), sorted(allow))

    def test_plan_conflicts_found(self):
        # C4, C5, C7, C8, C9 of docs/ALLULATOR_PLAN.md
        for key in ["application-class"]:
            self.assertIn(key, self.found)

    def test_native_libs_resolved(self):
        # C8, fixed in P12: engines/nx builds its hooks as libnxhook_impl.so and libnxmain_hook.so
        for key in ["native-lib libhook_impl.so", "native-lib libmain_hook.so"]:
            self.assertNotIn(key, self.found)
        self.assertIn("libnxhook_impl.so", self.out.d["native-lib"])

    def test_game_processes_resolved(self):
        # C4, fixed in P11: each engine's game has a process of its own
        for key in ["process :game", "process-literal :game"]:
            self.assertNotIn(key, self.found)
        self.assertEqual({"nx"}, set(self.out.d["process"][":nx_game"]))
        self.assertEqual({"mac"}, set(self.out.d["process"][":mac_game"]))
        for name in (":retro_game", ":vita_tool"):
            self.assertEqual({"retro"}, set(self.out.d["process"][name]))
        self.assertNotIn(":game", self.out.d["process-literal"])

    def test_ps4_stays_off(self):
        # Q2: PS4 is not supported. Elden Native's code for it is vendored, and nothing of ours may switch it on
        gradle = (audit.ROOT / "engines/nx/runtime/android/app/build.gradle").read_text(encoding="utf-8")
        self.assertIn("gradleProperty('ps4').getOrElse('false')", gradle)
        for f in ("gradle.properties", ".github/workflows/build.yml", "app/build.gradle.kts"):
            self.assertNotIn("ps4", (audit.ROOT / f).read_text(encoding="utf-8").lower(), f)

    def test_authorities_resolved(self):
        # C7, fixed in P13: every engine provider is <applicationId>.<engine>.<name>. The app's own need no second name.
        self.assertFalse([k for k in self.found if k.startswith("hardcoded-authority")])
        for auth, units in self.out.d["authority"].items():
            for unit in units:
                self.assertTrue(auth.startswith("<applicationId>." if unit == "app" else f"<applicationId>.{unit}."), f"{unit}: {auth}")

    def test_updaters_off(self):
        # P13b: a file the updater rule skips (the marker) belongs to an engine whose updater has a gate set to false
        self.assertFalse([k for k in self.found if k.startswith("engine-self-updater")])
        gates = {"wine": "engines/wine/app/src/main/java/com/winlator/cmod/core/UpstreamUpdates.kt",
                 "nx": "engines/nx/runtime/android/app/src/main/java/dev/nxnative/android/Updater.java",
                 "mac": "engines/mac/android-app/src/main/kotlin/com/K1rAQu/Machlator/AppUpdate.kt"}
        for unit, path in gates.items():
            text = (audit.ROOT / path).read_text(encoding="utf-8")
            self.assertIn(audit.UPDATER_OFF, text, path)
            self.assertRegex(text, r"(const val|static final boolean) ENABLED = false;?", path)

    def test_engine_folders_and_prefs(self):
        # C9/C10, fixed in P14: nx and mac keep to their own folder of each app folder and prefix their prefs files
        self.assertFalse([k for k in self.found if k.startswith(("data-folder", "engine-shared-root", "prefs-prefix"))])
        for name, units in self.out.d["data-folder"].items():
            kind, first = name.split("/")[0], name.split("/")[1]
            for unit in units:
                if unit in ("nx", "mac"):
                    self.assertEqual(unit, first, f"{unit}: {name}")
                elif unit == "wine":
                    self.assertNotIn(first, ("nx", "mac"), f"wine uses the {first} folder: {name}")
        self.assertIn("files/nx/lsfg", self.out.d["data-folder"])
        self.assertIn("files/mac/lsfg", self.out.d["data-folder"])
        for name, units in self.out.d["shared-prefs"].items():
            for unit in units:
                if unit in audit.PREFS_PREFIX:
                    self.assertTrue(name.startswith(audit.PREFS_PREFIX[unit]), f"{unit}: {name}")

    def test_resources_resolved(self):
        # C11, fixed in P15: what is left is the app's own icon and name winning (meant), and two files nothing uses
        res = sorted(k for k in self.found if k.startswith("resource "))
        self.assertEqual(["resource mipmap/ic_launcher", "resource mipmap/ic_launcher_foreground", "resource mipmap/ic_launcher_round",
                          "resource string/app_name", "resource xml/game_mode_config", "resource xml/locales_config"], res)
        # the app's icon must have the engines' qualifier, or their -anydpi-v26 icon wins on every phone
        self.assertTrue((audit.ROOT / "app/src/main/res/mipmap-anydpi-v26/ic_launcher.xml").is_file())
        self.assertFalse((audit.ROOT / "app/src/main/res/mipmap-anydpi").exists())

    def test_the_icons_of_the_home_screen(self):
        # one alias for each colour, all of them Allulator's window, one of them on: in the manifest, and what check_apk.py says of an APK
        import xml.etree.ElementTree as ET
        import check_apk
        android = "{http://schemas.android.com/apk/res/android}"
        app = ET.parse(audit.ROOT / "app/src/main/AndroidManifest.xml").getroot().find("application")
        icons = [(c.tag, {k.removeprefix(android): v for k, v in c.attrib.items()}) for c in app
                 if any(x.get(android + "name") == "android.intent.category.LAUNCHER" for x in c.iter("category"))]
        self.assertEqual([], check_apk.check_icons(icons))
        self.assertEqual(3, len(check_apk.check_icons([("activity", {"name": "com.winlator.cmod.MainActivity"})])))
        two = [(t, dict(a, enabled="true")) for t, a in icons]
        self.assertEqual(1, len(check_apk.check_icons(two)))
        # each colour of the app has its picture
        accents = (audit.ROOT / "ui/src/main/java/com/allulator/ui/Accent.kt").read_text(encoding="utf-8")
        for _, a in icons:
            colour = a["name"].removeprefix("com.allulator.app.Icon")
            self.assertIn(f"    {colour.upper()}(", accents)
            self.assertEqual(f"@mipmap/allulator_{colour.lower()}", a["icon"])
            self.assertTrue((audit.ROOT / f"app/src/main/res/mipmap-anydpi-v26/allulator_{colour.lower()}.xml").is_file())

    def test_the_release_flags_are_read_right(self):
        import check_flags
        self.assertEqual(("3", True, "armv8.2-a+lse"), check_flags.flags("clang -O0 -march=armv8-a -DNDEBUG -march=armv8.2-a+lse -O3 -c a.c"))
        ok = "clang -O2 -DNDEBUG -DDM_QUIET_BUILD=1 -c vka_draw.c"
        draw = str(audit.ROOT / "engines/nx/runtime/dm/gfx/vk_android/vka_draw.c")
        self.assertEqual([], check_flags.check("nx", [{"command": ok, "file": draw}])[0])
        for bad in (ok.replace(" -DDM_QUIET_BUILD=1", ""), ok.replace("-O2", "-O1"), ok.replace(" -DNDEBUG", "")):
            self.assertEqual(1, len(check_flags.check("nx", [{"command": bad, "file": draw}])[0]), bad)
        self.assertEqual(1, len(check_flags.check("mac", [{"command": "clang -O2 -DNDEBUG -c a.c", "file": "a.c"}])[0]))
        self.assertEqual(1, len(check_flags.check("wine", [])[0]))

    def test_two_apps_side_by_side(self):
        # what Android lets only one app on a phone have, in the two APKs of a build (app/build.gradle.kts, flavors)
        import check_apk
        def app(name, *more):
            return [(0, "manifest", {"package": name}), (4, "provider", {"authorities": f"{name}.update"}),
                    (4, "permission", {"name": f"{name}.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION"}), *more]
        a, b = (app(n) for n in check_apk.NAMES)
        self.assertEqual([], check_apk.check_names(a) + check_apk.check_names(b) + check_apk.check_pair(a, b))
        fixed = (4, "provider", {"authorities": "com.winlator.files"})
        self.assertEqual(1, len(check_apk.check_names([*a, fixed])))
        self.assertEqual(1, len(check_apk.check_pair([*a, fixed], [*b, fixed])))
        self.assertEqual(1, len(check_apk.check_pair([*a, fixed], b)))   # not the same app
        self.assertEqual(1, len(check_apk.check_names(app("com.other"))))
        self.assertEqual(2, len(check_apk.check_pair(a, a)) - 1)   # the same name twice: one line for that, one for each thing
        # the same files in both
        files = {"lib/arm64-v8a/liba.so": (1, 10), "classes.dex": (2, 20)}
        whole = [f"lib/arm64-v8a/{x}.so" for x in check_apk.LIBS] + [f"assets/{x}" for x in check_apk.FILES]
        self.assertEqual([], check_apk.check_whole(whole))
        self.assertEqual(["missing: lib/arm64-v8a/libwinlator.so", "missing: assets/imagefs.tar.zst"],
                         check_apk.check_whole([n for n in whole if "libwinlator" not in n and "imagefs" not in n]))
        self.assertEqual(1, len(check_apk.check_whole([*whole, "lib/arm64-v8a/libnxhost_er.so"])))
        self.assertEqual([], check_apk.check_same(files, dict(files), 2))
        self.assertEqual(1, len(check_apk.check_same(files, {**files, "lib/arm64-v8a/liba.so": (3, 10)}, 2)))
        dex = {**files, "classes.dex": (3, 20), "classes2.dex": (4, 20)}
        self.assertEqual([], check_apk.check_same({**files, "classes2.dex": (4, 20)}, dex, 2))   # one: BuildConfig, which has the app's name
        self.assertEqual(1, len(check_apk.check_same({**files, "classes2.dex": (5, 20)}, dex, 2)))
        self.assertEqual(1, len(check_apk.check_same(files, {**files, "assets/more": (3, 20)}, 2)))
        self.assertEqual(1, len(check_apk.check_same(files, files)))   # hardly anything was read
        # the flavors are the names that the check, the updater and the release know
        gradle = (audit.ROOT / "app/build.gradle.kts").read_text(encoding="utf-8")
        for name in check_apk.NAMES:
            self.assertIn(f'"{name}"', gradle)
        self.assertIn(f'"{check_apk.NAMES[1]}"', (audit.ROOT / "shell/src/main/java/com/allulator/shell/update/Updates.kt").read_text(encoding="utf-8"))
        # and no manifest of ours or of an engine fixes a provider's address or a permission of its own
        import re
        for unit in audit.UNITS.values():
            for m in unit["manifests"]:
                text = (audit.ROOT / m).read_text(encoding="utf-8")
                for found in re.findall(r'android:authorities="([^"]*)"', text) + re.findall(r'<permission\b[^>]*android:name="([^"]*)"', text):
                    self.assertTrue(found.startswith("${applicationId}."), f"{m}: {found}")
        self.assertIn("engines/retro/allulator/src/main/AndroidManifest.xml", [m for u in audit.UNITS.values() for m in u["manifests"]])

    def test_no_engine_translates_what_the_app_names(self):
        # a resource with a language qualifier beats the app's plain one on phones in that language: Winlator's values-en/app_name
        # named the installed app "Winlator" in every English and Portuguese
        import re
        def names(folder):
            for f in sorted(folder.glob("values*/*.xml")):
                for m in re.finditer(r'<(string|color|dimen|style|bool|integer)\s[^>]*?name="([^"]+)"', f.read_text(encoding="utf-8")):
                    yield f.parent.name, f"{m.group(1)}/{m.group(2)}"
        ours = set(names(audit.ROOT / "app/src/main/res")) | set(names(audit.ROOT / "shell/src/main/res"))
        self.assertIn(("values", "string/app_name"), ours)
        app = {name for _, name in ours}
        wrong = []
        for res in ("engines/wine/app/src/main/res", "engines/nx/runtime/android/app/src/main/res", "engines/mac/android-app/src/main/res"):
            self.assertTrue((audit.ROOT / res).is_dir(), res)
            wrong += [f"{res}/{q}: {n}" for q, n in names(audit.ROOT / res) if n in app and q != "values" and (q, n) not in ours]
        self.assertEqual([], wrong)

    def test_manifest_overlays_are_not_declarations(self):
        # the app's tools:node="merge"/"remove" entries edit an engine's component, they do not declare a second one
        self.assertNotIn("app", self.out.d["component"].get("com.K1rAQu.Machlator.DownloadService", {}))

    def test_relative_component_names_are_resolved(self):
        # .GameActivity of engines/nx and of engines/mac are different classes in different packages
        self.assertFalse([k for k in self.found if k.startswith("component ")])
        self.assertIn("dev.nxnative.android.GameActivity", self.out.d["component"])
        self.assertIn("com.K1rAQu.Machlator.GameActivity", self.out.d["component"])

    def test_winlator_msi_installer_is_not_an_updater(self):
        # components/offline/PackageInstaller.java installs Windows packages into Wine, not APKs
        self.assertFalse([k for k in self.found if "components/offline/PackageInstaller" in k])

    def test_every_process_literal_is_known(self):
        # every ":name" a unit's code compares process names with is declared by that unit's manifest
        for name, units in self.out.d["process-literal"].items():
            for unit in units:
                self.assertIn(unit, self.out.d["process"].get(name, {}), f"{unit} tests {name} but does not declare it")


if __name__ == "__main__":
    sys.exit(unittest.main())
