# Allulator plan: one app that plays Windows, Switch 2 and Mac games

Status: **v4 (2026-12-22), changed 2026-12-23** (section 8 has the decisions, section 6 phase G the work). App **Allulator**, package `com.allulator.app`, Android 13+. Test phone: OnePlus 15.

**What v4 changes, and why.** v3 joined four apps in one package and kept their screens for a while behind a list with a row for each
one. The owner installed that build and rejected it: *take their open-source code as services, and make one application that has all
their functions together, not a list with Windows, Switch and Mac in it.* So:
- One library, one way to add a game, one set of settings sorted by what they do. The engines are services behind it (section 4).
- An agreement comes first: people bring their own games, and Allulator does not support piracy or untrusted sources (section 5).
- The engines' home, library, store, first-start and updater screens are not in the app at all (P40), and a check on the built APK
  keeps it so (`tools/check_apk.py`).
- v3's facts were checked again. Section 9 lists what was wrong or missing.

Every fact in sections 1 and 2 was read from the cloned repos at these commits:

| Repo | Commit | Date |
|---|---|---|
| StevenMXZ/Winlator-Ludashi | `88d076d` | 2026-12-13 |
| Raphix91/BananaNative | `1d1f9fb` | 2026-11-05 |
| 0xm3trix/elden-native | `e615918` | 2026-12-20 |
| Wick3dPhant0m/BananaNative r0.4.0-preview (merged in P59) | `3b3805f` | 2026-12-19 |
| Wick3dPhant0m/BananaNative, branch `android` (merged in P69) | `ae54055` | 2026-12-25 |
| K1rAQu/Machlator | `9bcc0bd` | 2026-12-21 |
| K1rAQu/Machlator 0.6.16 (merged in P67) | `9f7dcd1` | 2026-12-25 |
| StevenMXZ/Winlator-Ludashi 5.1 (merged in P71) | `99a1bc0` | 2026-12-25 |
| Wick3dPhant0m/BananaNative, branch `android` (merged in P71) | `77f8aae` | 2026-12-27 |
| K1rAQu/Machlator 0.6.43 (merged in P71) | `9510956` | 2026-12-27 |

Anything not confirmed from code is marked **VERIFY**. It gets checked inside the patch that needs it, before code is written against it.

---

## 1. What each app actually is

| | Winlator-Ludashi | BananaNative | Elden Native | Machlator |
|---|---|---|---|---|
| Runs | Windows x86/x64 via Wine + Box64/FEX | Switch 2 games natively | Switch 2 games natively + **PS4** (experimental) | macOS arm64 games natively |
| App id | `com.winlator.cmod` | `dev.nxnative.android` / `dev.bananative.android` | `dev.eldennative.android` | `com.K1rAQu.Machlator` |
| Java package (JNI-bound) | `com.winlator.cmod` | `dev.nxnative.android` | `dev.nxnative.android` (**same as Banana**) | `com.K1rAQu.Machlator` |
| Code | 518 Java/Kotlin files, ~94.5k lines, XML + Compose | 70 Java files, ~15.8k lines | 244 Java files, ~46k lines | 104 Kotlin files, ~42.9k lines (`MainActivity.kt` alone is 277 KB) |
| minSdk / targetSdk | 28 / **28** | 33 / 35 | 33 (31 experimental) / 35 | 31 / 35 |
| AGP / NDK | 8.8.0 / 29.0.14206865 | 8.13.2 / 28.2.13676358 | 8.13.2 / 28.2 + 30.0 (Rust decoder) | 8.5.2 / 26.3.11579264 (real build is `tools/build_apk.py`: kotlinc + aapt2 + d8, not Gradle) |
| License | GPL-3.0 | MIT (+ GPL-3.0 LSFG) | MIT (+ GPL-3.0 LSFG) | MIT |
| Game process | main + `:vr_process`, `:labs_gpu_test` | `:game`, `:pack`, `:readiness`, `:selftest` | same + `:ps4`, `:ps4restart` | `:game`, `:steam` |

### BananaNative vs Elden Native
Elden Native is built on Banana Native v0.3.54 (`elden-native/BUILDING.md`). Its `runtime/` folder is that whole tree plus Elden's changes. P59 merged Banana Native r0.4.0-preview into it, P69 what came after that.
- 55 of Banana's Java files exist in Elden under the same package and class names.
- Elden's `dm/games` has **every** profile BananaNative has (Donkey Kong Bananza `040074A01BF12000`, Mario Kart World `0400C3F00006E000`, Pokopia `0400A3A01EE4C000`) plus 18 more Switch 2 profiles, Elden Ring `0400F5802371E000` among them.
- The only Banana-only Java file is `Fsr.java` (FSR 1). Elden covers the same switch (`DM_VK_FSR`) in `GameUpscaler.java:106`.
- The only other Banana-only item is `dm/tools/nx_extract`, a desktop .NET tool that isn't part of the APK.

**So Banana and Elden become one engine, "Switch 2", built from Elden's tree.** They can't be two engines anyway: same Java package, same class names, same JNI symbols.

---

## 2. Hard conflicts found (why "just merge them" breaks)

| # | Conflict | Evidence | Fix (patch) |
|---|---|---|---|
| C1 | Banana and Elden are the same package and classes | see above | One Switch 2 engine from Elden's tree (P04) |
| C2 | **targetSdk.** Winlator runs Wine/Box64 binaries from app data and stays at targetSdk 28 on purpose. The others target 35. | `Winlator-Ludashi/app/build.gradle:221-222` | The merged app is **targetSdk 28**. Then check Switch 2 and macOS under 28 on a device (P16): both run. Whether Android's game mode and performance hints work for an app of 28 is check 97 in [`DEVICE_CHECK.md`](DEVICE_CHECK.md), and open. |
| C3 | minSdk: the Switch 2 engine needs 33 | `elden .../app/build.gradle:42-43` | minSdk 33 (Android 13+) unless you say otherwise |
| C4 | Two engines use the same process name `:game` and both detect it with `endsWith(":game")`. A running Mac game would look like a running Switch game. | nx: `ExitWatch.java:139,149`, `ReadinessActivity.java:420`, `StorageUi.java:32`. mac: `GameActivity.kt:382`, `GameRemoval.kt:156`, `LibraryActivity.kt:198`, `MainActivity.kt:2667`, `SavesUi.kt:35` | `:nx_game` / `:mac_game` behind one constant, plus a CI grep gate (P11) |
| C5 | Duplicate native libs `libhook_impl.so`, `libmain_hook.so` | Winlator: submodule `libadrenotools/src/hook/CMakeLists.txt:1,8`. nx: `android/host/CMakeLists.txt:167,175` ("they must keep these names", line 156). PS4: `prepare_ps4.py` HOOKS | Rename nx's set and patch its loader (P12) |
| C6 | One APK has one lib packaging mode. Winlator extracts libs (`useLegacyPackaging true`), nx maps them from the APK. | Winlator `build.gradle:295`. nx `build.gradle:336`. Elden's own PS4 build already switches to extracted. | Extracted for all, then device-check nx (P12/P16) |
| C7 | Only one `Application` class allowed | `WinlatorApplication`, `NxApp`. `NxApp.applyTheme()` sets the night mode for **the whole app** (`NxApp.java:27`). | New `AllulatorApp` calls both inits, and the night mode gets scoped (P10) |
| C8 | Hardcoded provider authorities clash with the original apps if those are installed | `com.winlator.cmod.tileprovider`, `com.winlator.cmod.core.WinlatorFilesProvider`, `com.K1rAQu.Machlator.logs/.saves`. nx `LogProvider.java:19` uses `BuildConfig.APPLICATION_ID`, which becomes the *library* namespace once nx is a library module. | `${applicationId}.<engine>.<name>`, with code reading `context.packageName` (P13) |
| C9 | Storage folder clashes | mac: `filesDir/{games,logs,drivers,lsfg,steam,store,…}`. nx: `externalFilesDir/{saves,packs}`. Winlator: `filesDir/imagefs`, `/sdcard/Winlator/…` | nx and mac each get their own subfolder. Winlator keeps the root because imagefs is the most path-fragile (P14). |
| C10 | SharedPreferences share one folder | nx: `launcher`, `games`, `packcheck`, `touch_controls`, `ps4_launcher`. mac: `machlator_*`. Winlator: default + named | Per-engine prefix, enforced by the audit (P14) |
| C11 | Resource names override each other with no error | values: `ic_launcher_background`, `ui_accent`, `ui_surface`. files: `ic_launcher*`, `ic_settings`, `locales_config`, `ic_launcher_monochrome` | Rename + lint `resourcePrefix` (P15) |
| C12 | Each engine has a self-updater that would install the **upstream** APK over ours | nx `Updater.java`, mac `AppUpdate.kt`, Winlator `ActionsUpdateService` | Turn off all three (P13b) |
| C13 | Four different build systems, two of them Windows/Mac-only | `build-standalone.py` hardcodes `%LOCALAPPDATA%` and needs `bn-original.apk` v0.3.54 (sha256 `462157f5…`). Banana needs a Mac-built "pack stage". Machlator uses its own Python builder. | One Gradle build on Linux CI (P01, P03-P07) |
| C14 | PS4 path ships prebuilt, **binary-patched** libraries from the Daedalus 0.1.0 APK | `prepare_ps4.py` (`elden_overlay` patches instructions by address). DUAL.md: "review … redistribution … before any public release" | Behind a build flag, off by default (P08). Your call: Q2. |
| C15 | Duplicate stores | Winlator: Steam, GOG, itch.io. Machlator: Steam, GOG, Epic | Your call: Q3 |

### What the collision audit (P02) added
`tools/audit.py` scans every unit's manifests, code, resources and CMake files. It found everything above plus:
- **C9:** `files/lsfg` is used by both nx (`Lsfg.java:57`) and mac (`GameLibrary.kt:710`).
- **C11:** `string/app_name` is defined by wine (`res/values/strings.xml`), by nx (a `resValue` in its `build.gradle`) and by `:app`.
- **C12:** the self-updaters are spread over more files than listed:
  - wine: `core/UpstreamUpdates.kt`, `core/ActionsUpdates.kt`, `core/StableApkTransfer.kt`
  - nx: `Updater.java`, `UpdateCheck.java`, `ReleasePage.java`
  - mac: `AppUpdate.kt`, `AppRelease.kt`
- **Not conflicts:** `.GameActivity` / `.MainActivity` (different packages). Winlator's `components/offline/PackageInstaller.java` installs Windows packages into Wine, not APKs.

The current list, each conflict with the patch that removes it, is `tools/audit_allow.json` (28 entries at P02).

---

## 3. What is new and what is kept

- **New:** everything a person sees outside a game: the agreement, the first setup, Home, adding a game, a game's page, settings,
  artwork, licences. And one bridge for each engine, which does the engine's work without its screens.
- **Kept, changed only where needed:** Wine / X server / Box64 / FEX, the nx host and packer, the Machlator runtime, the activities a game
  runs in and their in-game overlays, and a few full-screen tools with no replacement yet (the on-screen controls editor), opened from an
  Allulator settings row.
- **Why the engines' packages keep their names:** native code binds to exact class names (`Java_com_winlator_cmod_core_GPUInformation_*`,
  `FindClass("com/winlator/cmod/core/AppUtils")`, `dev.nxnative.android.Native`). Renaming them means rebuilding native code across about
  180,000 lines, for something nobody sees.

---

## 4. Architecture: engines as services

```
:app          the one window (MainActivity), the start-up of each process (AllulatorApp), the merged manifest, the licence texts
:shell        every screen, in Compose, and the Model behind them. Knows engines only through :core.
:ui           what every window is drawn with: theme, colours, sounds, setting rows, and the one menu over every game
:core         GameEngine (what an engine must do), GameRef, settings as data, LibraryIndex, SharedDefaults, Pads (controllers), GameMenuSource
:engine-wine  Winlator-Ludashi as a library   (com.winlator.cmod)      -> WineBridge
:engine-nx    Elden Native as a library       (dev.nxnative.android)   -> NxBridge   Switch 2
:engine-mac   Machlator as a library          (com.K1rAQu.Machlator)   -> MacBridge
```

- Each engine has **one bridge** in its own package (so it reaches package-private classes) that implements `core.GameEngine`:
  first setup, the list of its games, `find` (what is this file?), add, remove, the checks before a start, settings, GPU drivers.
- The bridge is blocking, not `suspend` (engines/nx is Java). The app runs each engine on **one worker thread of its own**: their code is
  not made for two callers.
- A bridge never shows a screen. A start is an answer: start, ask this first, choose one of these, or cannot start because.
- **Settings are data** (`Setting.Toggle`, `Choice`, `Range`, `Text`, `Task`, ...) under a topic: Picture, Performance, Controls, Sound,
  Saves, Storage, System, Advanced. One screen draws them all. Rows of different engines on one subject sit on one page.
- What holds for every game (side bars, the performance overlay, the highest refresh rate) is one value in `SharedDefaults`. An engine
  reads it when the game has no value of its own.
- **One menu over every game** (`GameMenu` in `:ui`). An engine gives its rows (`GameMenuSource`); it has no menu of its own.
- **One set of controller settings** (`Pads` in `:core`) that each engine's game window asks before the game gets a button or a stick.
- Engines never depend on each other, and nothing outside `:app` names all three.

### Configs: one place each
| Layer | Lives in |
|---|---|
| App | `allulator` preferences (`AppPrefs`): view, theme, artwork key, the agreement's version |
| Every game's defaults | `allulator_shared` preferences (`SharedDefaults`), read by the engines too |
| One engine, one game | the engine's own store, as it was. The bridge writes where the game reads. No new formats. |

`GameRef.uid` is `<engine>:<key>`: the shortcut's `.desktop` path (Windows), the title and its folder (Switch 2; not the pack's path, which
changes with each Prepare), `GameEntry.id` (Mac).

---

## 5. What the app does

1. **The agreement** (before anything else; English, and Arabic on a phone in Arabic). Your own games only, no piracy, official and
   trusted sources, your responsibility. The button works after the box is ticked; "I don't agree" closes the app. A new version of the
   text asks everybody again. It can be read again in Settings › About. Nothing outside the app can start a game around it.
2. **First setup.** One screen: "All files access", then every engine's files, with one progress bar.
3. **Home has exactly three things:** the games, **+** and **⚙**. Grid, or a carousel with the game's banner behind it. No engine or
   platform names on it. Controller: A plays, Y opens the game's page.
4. **+** opens the phone's files. Pick a file (`.exe`, `.msi`, `.bat`, `.nup`, `.nsp`, `.dmg`) or open the game's folder and add that (a Mac
   `.app` is a folder too). Every engine looks at it, and the one that knows it takes it. Nobody is asked what type of game it is. If a
   folder holds several programs, Allulator asks which one is the game.
5. **A game's page** (hold its cover): Play, Game settings, Rename, Find a cover, Choose a picture as cover, Put on the home screen, Remove (with its files or without). Only here a small line says
   what kind of game it is.
6. **⚙** is sorted by what things do. Graphics drivers are one list: a driver is installed into every engine that takes it.
   Lossless.dll, from the person's own copy of Lossless Scaling, is picked once for all of them too.
7. **Artwork** from SteamGridDB with the person's own key, off until there is one. Only the game's name is sent, or what the person writes in "Find a cover" (P66). The method is Winlator's
   (search, first result, a 600x900 cover, a 920x430 banner), with a memory of names that were not found. A picture of your own always
   wins. Without art, a cover is the game's icon and name on a colour of its own.

Allulator never says where to get games. Three things the engines had were left out of its screens in the first v4 and are **back since
23 December, as they were in the engines** (Q13): "Start without Steam" for a Windows game (Goldberg), "Play without Steam" for a Mac game,
and the switch for disk images whose files were changed after the maker signed them. Each is off until the person turns it on, for one
game. In Winlator the first one existed only for games of its Steam login, which Allulator does not have (Q3): here it is a row of the game.
**Nothing the original apps can do is taken out without asking the owner first.**

---

## 6. Patch plan

Rules for every patch:
- **One concern per patch.** No patch changes two engines' internals.
- Every patch has a **"done when"** check that a machine or you can confirm: CI build, grep/audit gate, unit test, or a short device checklist.
- Claims about engine code cite `file:line`. Anything unconfirmed is a VERIFY step done at the start of the patch.
- The collision audit (P02) runs in CI from the start, so a regression fails the build instead of shipping.

### Phase A: foundation
- **P00 Repo bootstrap.** New repo. The three source trees are vendored at the pinned commits above (Banana for reference only). GPL-3.0 LICENSE + NOTICE for every upstream. *Done when:* a script checks the vendored trees match the pinned commits.
- **P01 Gradle skeleton + CI.** `:app` (empty Compose screen) and `:core`. Version catalog: AGP 8.13.2, Gradle 8.14.3, Kotlin 2.3.10 (since P03), JDK 17. GitHub Actions on ubuntu-24.04 with SDK 36 and NDKs 29.0 (wine) / 28.2 (nx) / 26.3 (mac, app). *Done when:* CI produces a debug APK.
- **P02 Collision audit** (`tools/audit.py`). Lists process names, provider authorities, `.so` names, SharedPreferences names, top-level data folders, resource names, and component class names across modules. It fails on new clashes; C4-C11 start on an allow-list that later patches empty. *Done when:* it reports exactly the conflicts in section 2.

### Phase B: each engine builds as a library (not in the APK yet)
- **P03 `:engine-mac`.** Port `tools/build_apk.py` (flags, `c++_static`, NDK 26.3, generated assets) to Gradle + CMake. VERIFY: read all of `build_apk.py` for extra steps. *Done when:* the AAR has `libmachlator.so`, `libmlr_vkhook.so`, `libmlr_lsfg.so`, `libmlr_fsr4lite.so`, `libmlr_steamhost.so`.
  - *Done (P03).* The glue is in `engines/mac/allulator/`: a library build file and a CMake wrapper around the upstream `android-app/CMakeLists.txt`. The Steam and Zink pins are read from `tools/steam_libs.py` and `tools/zink_libs.py`, and their SHA-256 sums are checked.
  - Found while doing it:
    - Upstream's CMake `RUNTIME_DIR` pointed outside the repo. That one line is fixed and listed in `engines/PATCHES.md`.
    - The NDK's default flags break the runtime: `_FORTIFY_SOURCE=2` breaks `&umask` in `darwin_crt.cpp`. So the wrapper uses `build_apk.py`'s flags only.
    - Kotlin moves to 2.3.10 for the whole build: the Steam libraries carry 2.2 metadata.
    - The native code links at API 33 with `--no-undefined`, so API 34 is not needed.
    - The translator id CMake computes matches `build_apk.py`'s.
- **P04 `:engine-nx` (Switch 2, Elden Ring only).**
  - Library plugin. Strip applicationId, signing and the apk tasks. Keep the `NX_*` BuildConfig fields.
  - `-PnxPackEngine=fake` first, so CI doesn't need the packer.
  - Fix `LogProvider.java:19` and the `BuildConfig.APPLICATION_ID` check at `Updater.java:143`.
  - *Done when:* `libnxhost_0400F5802371E000.so` builds on Linux.
  - *Done (P04).* The upstream `build.gradle` is converted in place and listed in `engines/PATCHES.md`.
  - The root `gradle.properties` sets `nxGames=0400F5802371E000`, `nxVersion=0.30`, `nxPlay=true` (play-app behaviour, not the test app's) and `nxPackEngine=fake`.
  - Found: Elden Ring is not in nx's own default `nxGames`. That list is Banana's 12 playable games, so P06 mostly means using it.
- **P05 nx on-device packer on Linux.** Replace the Windows-only `build-standalone.py` with Gradle tasks that:
  - fetch the Banana v0.3.54 APK by its pinned sha256 and pull `libpython3.14`, `libnxpack`, `libzbicdec`, `libcra`, `libdmsh_xlate`, `libSPIRV-Tools-shared` and the Python home out of it
  - build the Rust decoder (`liber_dcx.so`)
  - fetch MaliBridge and the Turnip zips at pinned hashes

  VERIFY: a downloadable URL for that exact APK. *Done when:* `-PnxPackEngine=native` builds in CI.
  - *Done (P05).* `engines/nx/allulator/make_stage.py` makes `build/nx-stage` before Gradle runs, and reads every pin from `build-standalone.py`. The root `gradle.properties` builds with `nxPackEngine=native` and the bundled Turnip drivers.
  - VERIFY result: the Banana APK is at `git.eden-emu.dev/Wick3dPhant0m/BananaNative/releases/download/v0.3.54/banana-native-v0.3.54.apk` (100 MB). Its SHA-256 matches Elden's pin.
  - The two Turnip archives and `libthorflow_skel.so` have no download of their own. They come out of Elden's v0.30 release APK, which is pinned here, and each is checked against `build-standalone.py`'s SHA-256.
  - Checked against Elden's release:
    - `libnxpack`, `libdmsh_xlate`, `libpython3.14` and `python.zip` are byte-identical.
    - `MaliBridge-source.zip` is identical apart from CRLF line endings (Elden builds on Windows).
    - `liber_dcx.so` and the MaliBridge layer are within a few percent once stripped (NDK 28.2 here, NDK 30 there).
  - nx's own translator check (`xlate_tree.py --check-lib`) passes.
- **P06 nx: add the Banana games.** Add DK Bananza, Mario Kart World, Pokopia and the other "playable" profiles to `nxGames`. VERIFY: Elden's UI changes (`EldenHome`, `Edition`, `HomeEdition`) don't assume Elden Ring. *Done when:* every `libnxhost_<id>.so` builds, the APK size per host is measured, and DK Bananza boots on your phone.
  - *Built (P06).* `nxGames` is Elden Ring plus the 12 games nx builds for Android: 5 playable (DK Bananza, Mario Kart World, Pokopia, Fire Emblem Fortune's Weave, Star Fox) and 7 in bring-up.
  - 13 hosts build in about 2.5 minutes. Each is about 6.2 MB (Ocarina of Time is 7.1 MB): 81.6 MB uncompressed, 36 MB compressed in the AAR.
  - VERIFY result: nx's own Home shows Elden's title screen only when the library is empty or holds just Elden Ring. With more games it shows the normal list. Allulator's Home replaces it in Phase E.
  - Still open: DK Bananza booting on your phone, at device checkpoint P16.
- **P07 `:engine-wine`.**
  - Library plugin, keeping the imagefs / Proton 11 (112.6 MB) / component-tools / Freedreno download tasks.
  - The libadrenotools submodule comes along.
  - Signing and the applicationId move out.
  - *Done when:* the AAR builds.
  - *Done (P07).* The AAR is 504 MB: ImageFS 193 MB, Proton 11 113 MB, Freedreno, the component tools, and 27 native libraries.
  - The build needs `glslangValidator` and Rust's `aarch64-linux-android` target. CI installs both.
  - Found for P09/P12: the engines bring clashing Java libraries. Bouncy Castle comes as `bcprov-jdk15on` 1.68 (wine) and `bcprov-jdk18on` 1.83 (mac). OkHttp comes as `okhttp` 4.9.3 (wine) and `okhttp-jvm` 5.3.2 (mac). zstd-jni and xz come in two versions each. Different module names mean Gradle keeps both, so the app build will report duplicate classes.
  - Also for P12: wine ships `libc++_shared.so`, `libz.so`, `libbz2.so`, `liblzma.so` and `libiconv.so`. P12's APK-level duplicate check covers them.
  - Left out for now: upstream's release CI bundles Khronos' Vulkan validation layer (about 20 MB) into jniLibs. Allulator does not.
- **P08 PS4.** *Withdrawn on 23 December: PS4 is not supported (Q2).* The build switch in our own parts, its two scripts and its checks are
  gone. Elden Native's code for it stays in the vendored tree, off. What it was: Port `prepare_ps4.py` behind `-Pps4=true`, default off.
  - *Built (P08).* `engines/nx/allulator/make_ps4_stage.py` runs `prepare_ps4.py` unchanged and fits its stage to Allulator: `nx_ps4_*` preferences, drivers and files under nx's folders.
  - `check_ps4_apk.py` compares every PS4 library in the APK with the pinned release and checks the one `libc++_shared.so` (the PS4 one, which is newer) has every symbol any library needs.
  - CI builds it only when the workflow is started by hand with `ps4`, and does not keep that APK (C14).
  - Still to see on a phone: a PS4 game. It needs your own decrypted copy.

### Phase C: all engines in one APK, old screens, reached from a debug list
- **P09 Manifest merge.**
  - `:app` owns `<application>` (AllulatorApp, label "Allulator", applicationId `com.allulator.app`, icon, targetSdk 28, minSdk 33).
  - The engines' LAUNCHER filters are removed with `tools:node="remove"`.
  - VR is dropped (Q9): Winlator's `XrActivity` and its `:vr_process` come out of the merged manifest, and the code stays in the module, unused.
  - Permissions are merged into one list.
  - Stores are out of v1 (Q3), so the store activities and services are removed from the merged manifest, along with Machlator's `:steam` process. Their code stays in the libraries, unreachable.
  - *Done when:* the merged manifest is reviewed line by line.
  - *Done (P09).* The app manifest settles every attribute the engines disagree on. The reasons are in its comments: localeConfig is dropped, extractNativeLibs=true, Vulkan 1.1 not required.
  - The merged manifest has:
    - one LAUNCHER
    - minSdk 33, targetSdk 28
    - 20 permissions
    - no `:vr_process`, no `:steam`, no VR features, no store components
  - Its known conflicts are left for later patches: `:game` in three components (P11), and the authorities `com.winlator.cmod.*` and `com.K1rAQu.Machlator.*` plus nx's `com.allulator.app.logs` (P13).
  - Java libraries: wine's `bcprov-jdk15on` 1.68, `okhttp` 4.9.3 and `okio` 2.x are moved to the newer ones mac pins (`bcprov-jdk18on` 1.83, `okhttp-jvm` 5.3.2, `okio-jvm` 3.16.4). `checkDebugDuplicateClasses` and the dex merge pass.
  - The full APK stops at `mergeDebugNativeLibs`: `libhook_impl.so` comes from both wine and nx. That is P12's conflict.
- **P10 AllulatorApp.**
  - Move the `WinlatorApplication` and `NxApp` bodies into static `init(app)` calls.
  - Limit `applyTheme` to nx screens.
  - VERIFY which init each process needs, and init only that.
  - Done:
    - `AllulatorApp` reads its process name and runs `WinlatorApplication.init` and / or `NxApp.init` from one table (`Processes`): main = wine + nx, `:labs_gpu_test` = wine, `:game` / `:pack` / `:selftest` / `:readiness` = nx. Machlator has no Application. An unknown process gets every engine's start-up.
    - `ProcessesTest` parses the engines' manifests (nx's `src/ondevice` one too, where `:pack` is) and fails on a declared process with no row. Components the app removes (`:vr_process`, `:steam`) are skipped.
    - nx's theme now applies per nx screen (`applyOverrideConfiguration` in `attachBaseContext`), not app-wide.
    - P11 changes the `game` row to `nx_game` and adds `mac_game` with no engine.
- **P11 Process names.** `:game` becomes `:nx_game` / `:mac_game`, and the 9 checks listed in C4 are updated. *Done when:* the audit finds zero `":game"` literals.
  - Done:
    - nx's GameActivity runs in `:nx_game`. Machlator's GameActivity and GameKeepAliveService run in `:mac_game`.
    - Each engine compares process names with one constant (`GameActivity.PROCESS`).
    - The audit finds no `":game"`: 24 conflicts, all listed. Its test checks each of the two names has one owner.
    - The merged manifest's processes: `:labs_gpu_test`, `:mac_game` ×2, `:nx_game`, `:pack` ×2, `:readiness`, `:selftest`.
    - AllulatorApp: `nx_game` gets nx's start-up, `mac_game` none.
    - nx's own Python checks `test_log_digest` and `test_android_gametask` pass (28 tests).
- **P12 Native libs.**
  - nx hooks become `libnxhook_impl.so` / `libnxmain_hook.so` (CMake `OUTPUT_NAME` + nx's loader).
  - Libs are extracted for all engines.
  - *Done when:* there are no duplicate `.so` names in the APK.
  - Done:
    - The app sets `packaging.jniLibs.useLegacyPackaging = true`.
    - `./gradlew :app:assembleDebug` builds the first full APK: `com.allulator.app`, one launcher (`com.allulator.app.MainActivity`), 75 `.so` files with no name twice, 836 MB debug.
    - wine keeps `libhook_impl.so` / `libmain_hook.so`; nx's are `libnxhook_impl.so` / `libnxmain_hook.so`.
    - The audit no longer counts the app manifest's `tools:node="merge"`/`"remove"` entries as components: 26 conflicts, all listed.
    - Still to see on the phone (P16): that nx runs with extracted libs.
  - Fixed after P16's first full CI build: the duplicate check stopped on `junixsocket-native-2.6.0.dll` and `libjunixsocket-native-2.6.0.dylib`. The `junixsocket-native-common` jar (engines/wine) holds its desktop libraries as plain files under `lib/<processor>-<system>-clang/`; the app leaves that folder out (`packaging.resources.excludes`).
- **P13 Authorities.** Every provider becomes `${applicationId}.<engine>.<name>`, and the code reads `packageName`.
  - Done:
    - The merged manifest's authorities: `com.allulator.app.wine.tileprovider`, `.wine.files`, `.mac.logs`, `.mac.saves`, `.nx.logs`, plus androidx's `.androidx-startup`.
    - The code builds each one from `packageName` (wine `UpstreamUpdates`, mac `LogFileProvider.authority` / `SavesDocumentsProvider.authority`, nx `LogProvider.authority`).
    - The audit now wants `<applicationId>.<engine>.` on every engine provider: 20 conflicts, all listed. Its test checks every authority.
- **P13b Self-updaters off** (nx `Updater`, mac `AppUpdate`, Winlator `ActionsUpdateService`), with their UI hidden.
  - Done:
    - One `ENABLED = false` per engine: Winlator `UpstreamUpdates`, nx `Updater`, Machlator `AppUpdate`. Off means no network check, no download, no install, and no Updates row in that engine's settings (Machlator still shows the installed version).
    - Files only reached through a gate carry `allulator:updater-disabled`. The audit's test checks that each gate is there and is false: 12 conflicts left, all listed.
- **P14 Storage + prefs namespacing.** nx and mac data move under their own roots and their preferences get prefixes. Winlator stays as it is. VERIFY each engine passes its paths to native code from Java and never builds them in C.
  - Done:
    - nx keeps to `files/nx`, `cache/nx`, `no_backup/nx` and `<external>/files/nx` (`NxDirs`), Machlator to `files/mac`, `cache/mac` and `<external>/files/mac` (`MacDirs`). Winlator keeps the roots.
    - Found on the way: both engines wrote `files/lsfg` and `<external>/files/logs`, and Machlator's `LogCleanup` would have deleted nx's logs. Winlator's "clear cache" empties the whole cache folder, so it now leaves `nx` and `mac`.
    - Prefs: nx's are `nx_*`. Machlator's are all `machlator_*` (its per-game `game_<id>` too now). Winlator keeps its names and the default prefs file.
    - Native code: nx's host gets HOME, TMPDIR and its driver folder from GameActivity's environment. Machlator's runtime gets HOME and its folders from the launcher's extras. Neither builds an app path. (nx's driver check compares only the folder's last name.)
    - The audit:
      - It counts nx's and mac's folders as `files/nx/...` and `files/mac/...`.
      - It fails on a shared-root call in nx or mac code (`engine-shared-root`) or an unprefixed prefs name (`prefs-prefix`): 11 conflicts left, all resources (P15) and the Application class.
      - Its test checks that Winlator never uses a top-level `nx` or `mac` folder.
    - nx's own `test_android_*` suite: the same 27 failures as the untouched upstream tree in this Linux build (JVM and Mac-only checks), none new.
- **P15 Resources.** Rename the colliding names listed in C11, set `resourcePrefix` on new resources, and add the new app icon.
  - Done:
    - Renamed where two engines' copies differed and code used them: nx `nx_ic_settings`, `nx_ic_launcher_monochrome` (EldenHome's crest), `nx_ic_launcher_background` (a UI colour too). Machlator `mac_ui_accent`, `mac_ui_surface`.
    - The app's icon moved from `mipmap-anydpi` to `mipmap-anydpi-v26`, plus `ic_launcher_round` and a monochrome layer: the engines' `-anydpi-v26` icons would otherwise win on every phone. `aapt2 dump` of the APK shows Allulator's icon as the one `mipmap/ic_launcher`.
    - What the audit still lists is meant or unused: the app's `app_name` and launcher icons winning, wine's and mac's `ic_launcher_foreground` (only their replaced icons use it), and `xml/locales_config` (only the removed `localeConfig` names it). Its test pins that list.
    - `resourcePrefix`: Allulator's resources start with `allulator_`.
- **P16 DEVICE CHECKPOINT #1.** A temporary debug list opens each engine's *original* home screen. On your phone, each engine has to run a game exactly as its standalone app does, under targetSdk 28:
  - Winlator: imagefs installs under the new app id, a game starts.
  - Switch 2: Prepare and Play.
  - macOS: a game boots.
  - Also check APK size.

  *Not passed.* The owner rejected the build itself (see the top), so the phone check moves to P42, on the real app. `docs/DEVICE_CHECK_1.md` is replaced by `docs/DEVICE_CHECK.md`.

  - Built (waiting for the phone):
    - The app's MainActivity is the temporary list: Windows → `com.winlator.cmod.MainActivity`, Switch 2 → `dev.nxnative.android.MainActivity`, macOS → `com.K1rAQu.Machlator.LibraryActivity`.
    - The phone build is the release type, signed with the debug key until P41: 680 MB, libraries stripped (the app sets the engines' `ndkVersion`, without which AGP packed them unstripped, 787 MB).
    - Winlator's Stores buttons are hidden (they opened removed screens). Machlator's Store tab went with its library screen (P40).
    - Release lint read the manifest's `tools:node="remove"` entries as activities it cannot instantiate: they carry `tools:ignore="Instantiatable"`.
    - CI builds the release type too, fails on a native library name that is in the APK twice, and uploads `allulator-test-apk`.
    - What to try was in `docs/DEVICE_CHECK_1.md`, now replaced by `docs/DEVICE_CHECK.md`.

- **P16b Side-bar frames.** The black bars / pattern / right + guide / right + stats modes of the owner's own standalone builds, in all three engines (`AspectFrameView` in each `engines/<engine>/allulator`).
  - nx's art and words are Elden Ring's, whatever the game. mac's take the game's name and icon.
  - Still to see on the phone: the look, the dock's buttons and the sensors.

### Phase D: engines as services
- **P17 `:core`.** `GameEngine`, `GameRef`, settings as data, `LibraryIndex` (one list, last played first, cached; an engine that fails keeps
  its old games in it), `SharedDefaults`. *Done*, with unit tests.
- **P18-P20 One bridge per engine:** `WineBridge`, `NxBridge`, `MacBridge` in `engines/<engine>/allulator`. Each one sets the engine up, lists,
  recognises, adds, removes and starts its games. *Done when:* unit tests on made-up game folders pass for finding and naming, adding,
  stable keys, removal safety, the checks before a start, and settings written and read back.
  - *Done.* Tests: 53 (Windows), 48 (Switch 2), 48 (Mac). CI runs them. Of Winlator's own 368 tests 195 fail here: 189 ask for Android
    versions below our minSdk, 6 fail in code we did not change (2 for a Windows privilege, 4 not looked into). CI leaves them out.
  - Correction to v3: the start code is `ShortcutsFragment.runFromShortcut` (Windows), nx `MainActivity.launch` and Machlator's
    `MainActivity` launch extras. Each bridge makes every check those made.
  - A Windows game runs in the app's main process and ends it when it is left (as in Winlator), so Home starts again from its cached list.
- **P21 Artwork.** *Done* (`shell/art`). Nothing is sent without the person's key, and the picture's server never sees the key.

### Phase E: the one app (Compose, in `:shell`)
- **P22-P26 Design, Home, grid, carousel, view switch.** *Done.* The engine badges of v3 are gone.
- **P27 Adding.** *Done:* `BrowseScreen` over real paths (all three engines need paths, not the system picker's documents), then `find`.
- **P28 A game's page.** *Done.*
- **P29-P39 Settings.** One renderer and one page per topic replace v3's eleven screens, one per engine and kind. *Done* for what the
  bridges give; the list of what is not there yet is in section 7. `WholeAppTest` (`-Pscreens=true`, on a PC) opens the app with its three
  real engines and visits every page.
- **P40 The engines' own screens are out.** The app's manifest removes their home, library, first-start, store, frontend and updater
  components, their settings and test screens, and closes every way in from outside but the icon. `tools/check_apk.py` checks the built APK in CI: on the rejected
  build it reports 14 problems.
- **P43 The agreement** (new in v4). *Done:* `AgreementScreen`, before any engine is asked for anything. Tests: nothing runs before it.
- **P44 First setup** (new in v4). *Done:* storage access, then the engines' files, in one screen.

### Phase F: release
- **P41 Signing.** *Done:* the key was made at the owner's word and is in the repository's secrets (`docs/SIGNING.md`). The first build with it
  does not install over the older test builds; every later one does.
- **P42 Licences, release checklist, phone check.** Licences are in Settings › About (`app/legal.txt`; the texts are in the APK) with the
  address of the source. The phone check is `docs/DEVICE_CHECK.md`.
- **P45 The owner's own changes** (new in v4). The tweaks of the owner's five projects for their phone, moved in: side-bar frames (P16b),
  highest refresh rate, Android's game state, two-motor rumble, display mode, GPU heat relief, memory trimming, fast cores, background
  shaders, sensors, drivers and NPU packs. Each is listed in `engines/PATCHES.md`.
  - *Done*, compiled for all games; none of it has run on a phone. Two of them did nothing in the owner's own build, because the library did
    not export the functions: memory trimming (works now) and the live GPU floor (exported, but nothing calls it, as before).
  - Changed on the way: `DM_VK_ADPF_SPAN_ANY` stays 0, or "Keep GPU clock up" off would do nothing. Machlator's folder of drivers is not looked
    for in Download, where every app may put files.
  - Left out: package ids that imitate other games, and compiler flags for the OnePlus 15 alone (other phones would crash). Of two versions of the GPU heat relief, elden-native's (the newer) is used.

### Phase G: after the owner's first list (2026-12-23)
- **P46 Windows.** A game that never starts says why, with what is missing beside it. The game runs in a process of its own, so leaving it
  does not restart the app. "Keep the phone cooler". Search for saves on this phone, back up, restore. Ready-made shaders from a file.
- **P47 Switch 2.** The Xbox layout as one clear choice, in the settings and in the menu of a running game. Saves, shaders, players' profiles.
  Games can be renamed. A preparation that was cut off goes on by itself, and after an update the shaders are made again (a switch, on by
  default; never on a hot phone or a low battery). A game that ended by itself says why.
- **P48 Mac.** The picture goes to the screen's edge. Layout editor and graphics presets outside a game. A `.dmg` goes on installing while
  the app is closed. Saves, shaders, recordings.
- **P49 The app.** Android games in the library. Updates from inside (`shell/update`). Renaming. Shortcuts on the home screen. The whole screen
  to the edge, beside the camera too.
- **P50 One menu over every game** (`:ui`), in all three engines, by touch or with a controller.
- **P51 One page for controllers** (`Pads`): buttons, sticks, dead zone, vibration, what opens the menu, and a live test.
- **P52 Icon, colours and sounds.** The owner's design. `Accent` (:ui) has every colour, `UiSounds` the sounds, `LauncherIcon` (:app) switches the
  icon when the app is left.
- **P53 The rest of the design.** Every point of the owner's design was gone through again. The opening (logo, motion, sound), a cover that grows
  while its game starts, the platform's name under each game, the ring around a cover, a loudness for the sounds, sounds on vibrate too.
  Home's plus and gear are reached with a controller.
- **P54 Beside the picture.** One view for all engines (`SideView`, `SideArt`, `PlatformPattern` in `:ui`): the app's look, the platform's colour and
  pattern, our own icons (`Glyph`) and no emojis. It keeps clear of the camera, and says whether the processor is held back by heat or by the phone.
- **P55 Games without a picture** have one kind of card: the platform's pattern, the game's icon with its light, its name.
- **P56 Less heat in Windows games.** With a frame limit of 60 or less the screen runs at the lowest rate that fits. A game that holds its limit
  without the two fastest cores can be kept off them (`WineThreads`, in a game's Advanced settings), and gets them back when it falls behind. Off by
  itself: measured in Stray at 30 frames on 23 December 2026, five times 40 seconds with and without, it made no difference. fsync is not possible on Android: the
  phone does not let apps call `futex_waitv`, and this Proton build has it turned off.

- **P57 Seen on the phone** (OnePlus 15, 23 December 2026). Stray (Windows) steady at its limit of 30. Control (Mac) 27 to 31 at 1080p. Ocarina
  of Time (Switch 2) 15 to 55 in Kakariko, with a shader library that Banana Native had made. Home, the settings, the panel, the menu over a game and the
  copies of saves, with an Xbox controller. Fixed on the way: a controller whose stick trembles no longer takes player 1 in Windows games, any
  controller joins a Switch 2 game with one button, a killed game's screen no longer comes back empty, the preparing of shaders waits during play.

- **P58 Elden Ring, cooler.** One switch, "Keep the phone cooler", first in the game's settings (`NxCool`): 720p, 62.5 % 3D resolution and a limit of 30, the
  values the owner played with in Elden Native. Off brings back what was set before. It is off by itself until it has been measured on the phone (section 7).

- **P59 Banana Native 0.4.0.** Its release r0.4.0-preview (19 December 2026, `3b3805f`) is merged into `engines/nx/runtime`, with v0.3.54 as the common
  base. Elden Native has not moved (0.30), so its changes and Allulator's are carried over by hand: `engines/PATCHES.md` says what stayed and what the new
  release replaced. The daily code after that release is left out: the packer comes from a release's APK, and there is none for it.
  - One `libnxhost.so` holds every game's profile, was one library per game. The app now knows all 117 games Banana Native builds for Android (8 supported,
    109 experimental, Elden Ring among them), was 13.
  - The format of the shaders changed. Games prepared before are on the new host's list of older formats it plays (`vka_abi_compat.h`).
  - In the app: `.nx` files can be added, frame generation can be made from the game's own movement (one game has it so far), and the lists of processes and licences
    have the new parts.
  - Version 0.3.0 (code 4). 0.2.1 was never published, so 0.3.0's text names its switch too.
  - Elden Ring aims for 60 fps as in that release, for everyone; "Aim for 60 fps" turns it off, and "Keep the phone cooler" (P58) stays a switch of its own. What a release
    brings is for every phone, also those with a fan: offer a switch, do not leave it out.
  - Its new settings are in the app's own pages: cheat files (`NxCheats`), folders of games (`NxFolders`), gifts and events (`NxGifts`), a folder for the saves
    (`NxSavesFolder`), amiibo and volume in the menu, volume, frame generation and numbers for one game alone, the second screen. A button map for each controller is in
    "Your own button map".
  - Not seen on a phone yet. Look first at Elden Ring: its textures now get their real storage class (`DM_ER_TEXTURE_CLASS` sets another for a test), and
    the number of submission slots follows the load after a start of 12.
- **P60 Touch buttons that fit the game.** Every Switch and Switch 2 game opened with the buttons made for Elden Ring (upstream's default kind). They are Elden Ring's alone
  now; the others get the controller with two sticks, and "Like a phone game" has a plain look and places of its own there. "What fits the game" is the first
  choice and the default. Drawn in a test (`NxTouchTest`, `build/screens`), not seen on a phone yet. Version 0.3.1 (code 5).
- **P61 Elden Ring loads its saves again, and every touch button moves by itself.** 0.3.0 and 0.3.1 crashed each time Elden Ring's world loaded: its textures got their real
  storage class (P59) while its prepared data still held the small memory pool made for the old one. The game gets its own split back at launch. Seen on the phone with the two
  words changed by hand in the prepared data (the save that crashed 3 of 3 times loaded, then about five minutes of play); the build itself has not been on a phone yet.
  Elden Ring holds 30 evenly: our heat rule (P45) took the phone's CPU clock limit for heat at 50 degrees and let the graphics clock go. Late frames in the same place: 18 to 20 %
  with the rule, 0.2 to 0.7 % without it, at the same battery current (Elden Native: 0.9 to 4.3 %). Measured with a live switch, not with the build.
  "Move and resize the buttons" in the menu over a Switch game now takes one button at a time in both kinds, with Smaller, Bigger and Hide. Windows and Mac games had that already.
  Version 0.3.2 (code 6).
- **P62 PlayStation, PlayStation 2, PSP and PS Vita games** (asked for on 24 December 2026: the most used, most stable and still maintained emulators). For the first three, libretro cores behind one host of
  ours (`engines/retro/allulator`): one window, one set of touch buttons, one menu, one library for all of them, so a further console with such a core is a small step.
  - *Which ones.* PSP: PPSSPP, the only one anybody uses. PlayStation 2: ARMSX2, the PCSX2 for ARM that is being worked on; AetherSX2 has stopped, and NetherSX2 is a patch of its
    closed app, so nobody may ship it. PlayStation: SwanStation, DuckStation's last GPL version, kept up by the libretro team; DuckStation itself is under CC BY-NC-ND now, which forbids this.
    PS Vita: Vita3K, the only one there is.
  - *The host* (`host/`): loads a core, gives it Vulkan through libadrenotools (so added GPU drivers work), sound (AAudio) and up to eight controllers, shows its picture with one of three filters,
    and runs the game's clock. A core never gets a window, a file picker or a menu of its own.
  - *Finding games.* Each image is looked into (.iso, .bin and .cue, .chd, .cso, .zso, .pbp, .m3u and more), so a disc goes to the right console whatever its name is. Several discs are one game.
  - *BIOS.* PlayStation 2 needs the person's own; the app asks for it at the first game and checks that it is one. PlayStation starts with OpenBIOS and takes an own one too.
  - *Settings.* The important ones have a name of ours under Picture, Performance, Sound, Controls and System; every other setting of a core is on one page, "Every setting".
  - *Saves.* Memory cards go out and come in as one file, with the five before that kept. Saved moments in the menu, and "Go on from where you left".
  - *PS Vita.* Vita3K is no libretro core. It is built as one library (`libvitacore.so`) and brings SDL's window (`VitaActivity`); the panel, touch buttons, numbers and menu over it are the same class
    as over the other consoles (`Over`). Games are installed, so adding one copies it in, and that runs in a process of its own (`:vita_tool`). Games from the shop need the console's own
    system files, homebrew does not. The back of the console is the "BACK" touch button. It has no saved moments and no fast forward, because its core has none.
  - *PS Vita, left out for its licence:* `psvpfstools` and `zrif`, which open encrypted packages, came without one. Encrypted games and encrypted saves can't be used.
  - *Left out:* the cores' OpenGL pictures (Vulkan is the one the host has), PPSSPP's VR mode, the emulators' own screens.
    A changed PS Vita game takes the place of the one that is there, which is kept until the new one is complete.
  - Seen on a virtual phone (Android 16, its processor translated) on 25 December 2026, with small test programs of our own: PlayStation on OpenBIOS, PSP and PS Vita run, with picture, buttons, sticks,
    touch, the back of the PS Vita, menu, leaving and coming back. PlayStation 2 asks for its BIOS. Version 0.4.0 (code 7).
    All four were then played on the owner's phone (OnePlus 15) on 25 December 2026, with real games, and work.
- **P63 Nintendo 64, GameCube, DS, 3DS, Game Boy, Game Boy Color and Game Boy Advance games** (asked for on 25 December 2026, by the same measure as P62). Five more libretro cores behind the same host.
  - *Which ones.* Game Boy, Color and Advance: mGBA. DS: melonDS, in its libretro form melonDS DS. Nintendo 64: Mupen64Plus-Next. GameCube: Dolphin, the only one there is, in the libretro team's form.
    3DS: Azahar, which the people of Citra and Lime3DS carry on together. All are maintained, and each is the one most people use on a phone, or what that one is built on.
  - *The host* learned what they need: OpenGL ES beside Vulkan (for the Nintendo 64's fast way), a finger on the picture, the phone's tilt, the microphone, and a file of the game inside a .zip.
  - *Two screens.* DS and 3DS games start with both side by side, as a phone is held. The SCR button and "Next way to show the two screens" go through the other ways. The DS's lid is in the menu.
  - *Finding games.* Each file is looked into: what it is, its title, and the picture DS and 3DS games carry. .z64 .n64 .v64, .nds .dsi, .3ds .cci .cxi .3dsx and the packed .zcci kind, .iso .gcm .rvz .wia .ciso .gcz .tgc .dol, .gb .gbc .gba,
    and one game in a .zip. An encrypted 3DS game, a Wii game and a game for the DSi alone are refused with the reason.
  - *BIOS.* None is needed. Own ones of the DS, DSi, Game Boy, Color and Advance can be added. A DS copy that is still encrypted needs the DS's two.
  - *Microphone.* Android asks when a game begins to listen, not before, and only once.
  - *Left out:* Wii games (and the Wii's keys), encrypted 3DS games, .cia installers and Nintendo's 3DS keys, the cameras (Game Boy Camera, DSi, 3DS), sharper DS pictures (its core draws them only with
    desktop OpenGL), the Angrylion way for the Nintendo 64, playing together over a cable or the net, the GameCube's start screen, raw GameCube memory cards (single .gci saves come and go), .7z, a .zip with several games or above 1 GB,
    both screens upright, saves and cheats of packed 3DS games.
  - Seen on a virtual phone (Android 16, its processor translated) with small test programs of our own: every console runs, with picture, buttons, sticks, touch, the change of screens,
    saving, saved moments, leaving and coming back, the DS's lid and microphone, and a cheat on the Game Boy.
    Its graphics driver gives less memory than it says, so the GameCube core needs a trick there that is not in the app, and it lacks what the Nintendo 64's exact way needs: that way says so, and has not been seen drawing. No real game and no real phone yet. Version 0.5.0 (code 8).
- **P64 Fewer words.** Every page and menu says only what one needs to act. No setting is gone.
  - *Notes* that repeated a title are gone. A row with a list shows what is chosen, and its note is in the list. `Setting.Choice.warning` is what is wrong now, and stays on the row.
  - *Settings for all games* have one card for each platform on a page (`oneForEachTopic`), so "For Switch 2 games" does not stand on every row.
  - *One word for one thing*: GPU, GPU driver, frames per second, Added frames, Touch controls, Older saves, Ready-made shaders, Controller in every game / in this game.
  - *Looks*: colour marks what is chosen, in focus or switched on, and the one main button. No dots between words. A long value, such as a folder, stands under its title.
  - Nintendo 64: a row that belongs to the other way of drawing is not shown.

- **P65 Home by platform.** Settings, Look and sound: Home is a grid or one row, and "Group by platform" (off) sorts either of them. The two are independent.
  - *Grid*: a heading for each platform with its games under it, one page to scroll.
  - *One row*: one platform at a time. Up and down, or a swipe, goes to the next, which slides in from that side while the last one leaves. Each platform remembers its place in the row.
  - The platforms keep their places, whichever game was played last. One without games has no shelf, with a single platform there is nothing to group, and its name does not stand under each cover again.
  - A controller reaches everything as before (Q17): down from the last platform, or right from the last game, goes to + and ⚙.

- **P66 Find a cover.** A game's page, Find a cover: the game's name is there to be changed, and the search shows the covers of the games that SteamGridDB finds by it, each game under its name.
  - What was picked stays, and an automatic search never replaces it. "Choose a picture as cover" takes one from the phone, as before.
  - It needs the person's own SteamGridDB key, as the automatic covers do. Without one the page leads to where it is set.

- **P67 Machlator 0.6.16.** Merged into `engines/mac` with the import as the common base; `engines/PATCHES.md` says what stayed ours.
  - *New for a player*: Baldur's Gate 3, Path of Exile 2, Cronos, Frostpunk 2, NBA 2K26 and Control are on its list of games that run. Mesh shaders on every driver, real multisampling,
    fewer stops for new shaders, less memory, a black screen with AMD's driver, a `.dmg` over an older version.
  - *In the app's own pages*: the numbers over a game one by one, with their place, size and background; "Steadier fine details" for FSR; aiming by moving the controller; "Move unused memory to storage"; Path of
    Exile 2's shadows, plants and weather; the new test switches.
  - *Left out*: what needs a store login (Steam Cloud, updates and branches from Steam, store pages), its launcher with its themes, and its own updater.
  - Its authors tried 0.6.14 to 0.6.16 on a computer only, and nobody has seen the merge on a phone. Look first at a game that ran before: speed, flicker, and how long its first start takes.

- **P68 Controller engaged.** When a controller connects, a full-screen animation says so with its name, and then shows the page as it was. Made after the owner's design, at 0.8 of its speed by their choice.
  - It shows in the app's own pages, for a controller that comes while the app is open. A game is never covered.
  - A touch or any button ends it at once. The sound is one of the look's family (Wood, Glass, Pixel) and follows the app's sound setting, the vibration comes from the controller itself, or from the phone if it has none.
  - With Android's animations switched off, a still picture takes its place.

- **P69 Banana Native of 25 December 2026.** Its branch `android` at `ae54055`, about 500 changes after r0.4.0-preview, is merged into `engines/nx/runtime`; `engines/PATCHES.md` says what stayed ours.
  - *New for a player*: 307 games to try, were 117. Those that nobody has tested yet say so on their page, and the app asks once before the first start. `nxExperimentalGames` in `gradle.properties` turns them off.
    A new screen at a game's start with its progress and Skip, less stutter and less memory, corrections for single games and for Qualcomm's and Mesa's drivers.
  - *In the app's own pages*: Console mode (docked or in the hand), limits of 90 and 120, "Never drop to 30 fps" where a game can, a finger on the picture as a mouse or as plain touch, when the second screen opens by itself,
    a report on the GPU, the list of pipelines. Cheats and mods for every game, not only for the supported ones.
  - A Switch 2 Edition's settings are now written for the edition. They went to the original game before and had no effect.
  - A game without a resolution of its own starts at the largest 16:9 size that fits the phone's screen, was 1080p.
  - *Left out*: their "Report compatibility", which writes to their own list of problems, their Home, and their second look for the numbers over a game.
  - *Waits for their next release*: three corrections of the shader translator, because the app takes it from a release.
  - Its tests in C pass on the owner's phone (one looks for a folder that is not there, in their own version too). Nobody has seen a game run with it. Look first at Elden Ring, then at a game that ran before.

- **P70 The speed review of 25 December 2026.** [`AUDIT_2026-12-25.md`](AUDIT_2026-12-25.md) has it point by point: what was found, changed, done differently and why, and what is open.
  - Two APKs from one build of the engines, `com.allulator.app` and `com.ludashi.benchmark`. Faster defaults for Windows, Switch 2 and the consoles, each with a row to go back. Performance hints and the game state for the consoles.
    Heat counts on a Mac game only when it lasts. RAM saver, 720p and a limit of 30 where big Switch 2 games had been too much for a phone.
  - *Also in it*: Switch games can be prepared again (0.6.0 could not finish it), and an update does not ask for it when complete shaders are there. Prepare has its button with two halves, make or look for a folder.
    Drivers, `Lossless.dll` and the files for the AI processor are added in one place for every engine. The side bars show a pattern from the start. The motors of a Razer Kishi V3 Pro.
  - *From the first evening on the owner's phone*: the second name did not lift the clock limits, Android's performance mode for the app did. The app says once before a game, and in Performance, when
    that mode is off (`Model.performanceOff`). Only the person can turn it on.
  - *Not measured*: whether any of it is faster. Checks 95 to 107 of `DEVICE_CHECK.md`.

- **P71 A folder for each game, and new versions of eight engines.** The owner's wish: a game's files, saves and shaders were in many places, and nobody could find them.
  - *The folder*: `Games/<name>` on the phone, with `game`, `saves`, `shaders`, `logs`, and `saved moments`, `cheats`, `textures` or `save copies` where a game has them. A game that is added goes into it. One that
    was in the library goes when the person says so ("Move to its own folder"). `GameFolders` in `:core` has the rules; each engine puts its things there (`NxHome`, `WineHome`, `MacHome`, `Home`).
  - *How*: the files really are in the folder. The Switch engine reads them there. The consoles and the Mac engine's shaders are reached by links from inside the app. The saves of Windows and Mac games are in both places,
    because these engines need them inside, and `SaveMirror` keeps the two the same before and after a game.
  - *Nothing is deleted by bringing something in*. What was in its place goes to `older`, and so does the file that was picked. The folder stays when Allulator is uninstalled.
  - *In a game's sheet*: "Import save" and "Import save folder". They were in the game's settings.
  - *New versions*: Winlator-Ludashi 5.1, Machlator 0.6.43, Banana Native of 27 December 2026, ARMSX2 3.1, Dolphin 2612, and PPSSPP, mGBA and Vita3K of these days. `engines/PATCHES.md` says what stayed ours.
  - *Held back*: SwanStation, which was written anew within three days and has no release of it, and Azahar 2128, an alpha.
  - *Not seen on a phone*: all of it. Checks 108 to 122 of `DEVICE_CHECK.md`.

- **P72 What GameHub 7 has.** The owner's wish: its good features, but no Steam.
  - *Shaders*: Windows games start with async DXVK. A game that still had DXVK as it came moves over once; one with a chosen version stays.
  - *Cross86*: a third way to run a PC game's code, beside FEXCore and Box64. Not the default: others measured it as fast as FEXCore, and slower at a game's first start.
  - *Rutabaga*: GameHub's GPU drivers are among the drivers to download.
  - *Speed on this phone*: every time a Windows game is played for two minutes or more, its frame rate and settings are kept, and the settings of any of the last twelve times can be used again. GameHub shows the results of other people from its server; these are the phone's own.
  - *A folder of games* can be added in one step, for every platform.
  - *Not taken*: GSFG, GameHub's frame generation, is closed. ZeroFG, WFG and Lossless Scaling are here. Its server's settings are not ours to copy.
  - *The camera's ring in the side bars*: many phones, the OnePlus 15 among them, report a box from the screen's edge and not the hole. `CameraHole` finds the hole in it.
  - *Find games on this phone*: "Add a game" has a row that looks through the storage and the cards, for at most two minutes, and lists every game that is not in the library. Nothing is ticked beforehand. GameHub's page calls it auto scan.
  - *A black screen*: on 29 December 2026 the owner's Another Crab's Treasure stayed black after its intro (OnePlus 15, Allulator 0.7.0). Every thread of the game slept and only the sound went on: its parts waited for each other. With "Speed or stability" on Compatibility it went on. So Fast, the start value since 0.6.1, was the cause in this game: it leaves out the memory order that PC games expect (`FEX_TSOENABLED=0`).
  - *In between again*: Windows games begin with Intermediate ("In between"), and what 0.6.1 had made fast changes once. A game with another choice stays. Fast can still be chosen. Not measured: whether Intermediate alone also cures that game, and what it costs in frames.
  - *A stuck game* is noticed (`GameWatch.Stuck`): no new frame for a minute while the game takes less than a fifth of one core. Then Allulator says so and offers Compatibility.
  - *In the game's sheet*: "Speed or stability" is also in the sheet of a Windows game (long press), because the owner could not find it in the settings (`GameEngine.speed`).
  - *Which GameHub*: the one that was looked at was BannerHub 7, a rebuild of GameHub 7.0.0 by XiaoJi. The owner named gamehub.xiaoji.com afterwards, and it is the same app.
  - *Not seen on a phone*: all of it. Checks 123 to 133 of `DEVICE_CHECK.md`.

- **P73 Buttons on the screen: Auto.** The owner's report: a Windows game showed the touch buttons with a controller connected, while its settings said "None".
  - *The cause*: "None" was not kept. Such a game took the layout that was used last in any game, and nothing looked for a controller.
  - *Now*: Auto, Always or Never, and the layout is a row of its own. Auto is what a game begins with. The buttons go when a controller is connected and come back when it is gone.
  - *The other systems* hid theirs already. Their first choice is called Auto now too.
  - *A change*: a Windows game that had "None" shows buttons when no controller is connected. "Never" is kept.
  - *Not seen on a phone*. Checks 134 and 135 of `DEVICE_CHECK.md`.

- **P74 The overlay and the FPS limit of Windows games.** The owner's report: the numbers stayed although they were turned off, their name was odd, and the FPS limit was not to be found.
  - *The overlay*: the first start of a game with the overlay on saved "Modern" as that game's own choice, which nobody had made. It is no longer saved, and once after the update it is taken out of the games. Somebody who chose "Modern" for one game on purpose has to choose it again if Allulator's own setting is off.
  - *The names*: "Numbers over the game" is "Performance overlay" and "Frames per second, at most" is "FPS limit", on every system.
  - *The FPS limit* of a Windows game was under Picture, and is under Performance now like on the other systems, in the settings and in the menu over a game.
  - *Not seen on a phone*. Checks 136 to 138 of `DEVICE_CHECK.md`.
- **P75 A calmer controller animation.** The owner asked for the one of P68 with less of what looks generated. It was reviewed by the rules of Emil Kowalski's `improve-animations` skill (github.com/emilkowalski/skills, MIT).
  - *Gone*: the buttons that press themselves with their rings, the crosses and dots, the flash and the bounce when the halves meet, the outlines that fly out, the shaking screen, the words that spring in.
  - *Kept*: the two halves, one hit, the screen that becomes the A, the way back through the A's screen, and that any button or a touch ends it.
  - *Changed*: it shows the controller's name and "Connected". 2.15 seconds, not 2.9, at the same speed the owner chose. The camera starts and stops softly. Three beats are left in the sound and the vibration. The sounds come from `tools/engage_sound.py`.
  - *Seen* as pictures from the app's own drawing, upright and sideways. *Not seen on a phone*. Check 140 of `DEVICE_CHECK.md`.
- **Open: the movies of Persona 4 Arena Ultimax.** Measured on the owner's phone: about one new picture in 0.9 seconds during a movie, with the game's main thread at 100%. The game itself held its limit of 30. Shaders are not the cause, and decoding the movie takes little. The first suspect is the ordered memory access of Intermediate, the start value since 0.8.0, and it is not proven: DXVK 2.3.1 asks for cached memory for the pictures a game writes, where that access was fast in a test. Check 139 decides it.

*Done* means: written, and its unit tests pass on a computer. What P57 does not name has not been seen on a phone.

---

## 7. Not done, and what only a phone can show

- **One phone, one game of each kind** (P57). The rest of `docs/DEVICE_CHECK.md` is still to do, and no other phone has been tried.
- **Ocarina of Time fills the memory** when saves are loaded again and again in one run: after three, 11 GB with the swap and 2 to 7 fps. A new start of the game puts it right.
  The cause is not known. The textures' limit (`vka_texlimit.h`) is the first place to look.
- **Elden Ring runs hot as it comes.** P70 starts it at 720p with a limit of 30; whether that is enough is check 99. What was measured before: at its own 1080p, limited to 30, the graphics chip stood at 104 to 105 degrees, took about 26 ms a frame, and the phone held the
  middle cores at 1228 MHz (23 December 2026). The owner played it cool in Elden Native at 720p, 62.5 % 3D resolution and a limit of 30: 18.5 ms a frame. The same rows are in
  the game's settings here, but the owner's choices did not come over with the game. "Keep the phone cooler" (P58) now sets them at once. Measured on 24 December 2026, build 0.3.1, the Stranded Graveyard, limit 30:
  at 1080p, "Balanced": 26 fps on average, 25.4 ms of GPU a frame, 3.4 % of the frames dropped, the chips at 99 to 104 degrees. At those cooler values: 29.7 fps, 18.4 ms, 0.4 %, as in
  Elden Native (29.9 fps, 17.6 ms, 0.3 %). It was still uneven, which P61 puts right. The heat comes from the resolution: at 900p and 100 % the chips went from 79 to 88 degrees in
  a minute, at 720p and 62.5 % they stayed at 50 to 59 on the battery. After a hot session the phone held the middle cores at 1113 MHz until the app was closed for good.
  The two lines the owner had in Elden Native's `env.txt` were tried: `DM_VK_ENC_SPIN=0` changes nothing, `DM_VK_GPU_FLOOR_AUTO=1` is less even than the fixed clock.
  Next: the open world for ten minutes from a cold phone, then choose what a phone starts with.
- **PlayStation controllers** have been tried in tests only: rumble and the light over Bluetooth; the fine vibration and the triggers with a cable.
- **Look first at**, on the phone:
  - Mac games that flicker or have broken effects: the barrier changes of P45 (`MACHLATOR_HOST_PROLOGUE=1` puts the first one back).
  - Ocarina of Time's walls and trees: with "Keep cave walls" on, every 3rd split may not be enough on an Adreno 840
    (`DM_VK_OQ_SPLIT_EVERY=1` is every one).
  - Switch 2 hosts: `-O3` with ThinLTO is new here.
- **Smaller gaps.**
  - Switch 2: a new choice of controller buttons works at once, but the pictures of the buttons in the game change at its next start.
  - Mac: a layout is saved to a file, or added from one, on the settings page and not in the running game's menu. The words on the start
    screen of a game still follow the phone's language where that is Russian or Ukrainian.
  - Windows: without the permission for notifications a game runs without its foreground service. Repairing the Windows files deletes Proton
    versions that were downloaded.
- **Stores** (Steam, GOG, Epic, itch.io) are not in v1 (Q3). Valve's Steam client files that Winlator carries are left out of the APK.
- The app's own texts are in English, by decision (Q14). The agreement is in English and Arabic.
- Typing text (a name, a key) needs the phone's keyboard: there is none for a controller.
- What a Kishi V3 Pro's four extra buttons send to Android is not documented. The controller test takes whatever they send.

---

## 8. Decisions

| # | Question | Decision |
|---|---|---|
| Q1 | BananaNative | Built from Elden's tree (one Switch 2 engine) |
| Q2 | PS4 | **Not supported** (2026-12-23) |
| Q3 | Stores | None, and no logins (confirmed 2026-12-23) |
| Q4 | Android version | Android 13+ (minSdk 33) |
| Q5 | SteamGridDB key | Your own key, pasted in Settings. No embedded key. |
| Q6 | Name / package id | **Allulator** / `com.allulator.app` |
| Q7 | Repo | GitHub, `m4xmya/Allulator`. It is **public** (v3 said private). GitHub builds only what reaches `main`, or a branch when asked by hand. |
| Q8 | Test phone | OnePlus 15 |
| Q9 | VR / Quest | VR entry and `XrActivity` removed from the app. Code stays unused. |
| Q10 | One app or a launcher | **One app** (2026-12-22). Engines are services. |
| Q11 | Agreement | Needed, before anything else (2026-12-22). |
| Q12 | Platform names on covers | Not on the cover. Under it, in the row and in the grid, as in the owner's design (2026-12-23; before: only on the game's own page). |
| Q13 | Steam stand-ins, changed disk images | Offered as the engines offered them, off by default (2026-12-23; the first v4 had left them out). |
| Q14 | Language | English. No Arabic UI (2026-12-23). |
| Q15 | Publishing | A public release from 0.2.0 on (2026-12-23). |
| Q16 | Updates | From inside the app, from this repository's releases, asked for or once a day. |
| Q17 | One look | Home, settings, the menu over a game and the controller settings are the same for every kind of game, and all of it works with a controller alone (2026-12-23). |
| Q18 | Icon, colours, sounds | The owner's design (six colours, three sets). A new install starts with Bone and Wood until the owner chooses otherwise. |

---

## 9. What was wrong or missing in v3

Wrong: the repository was called private (Q7). Kotlin and NDK versions (P01). The API of section 4, DataStore, and the screens in `:app` were
never built that way. The launch code's places (P19). Windows also takes `.msi` and `.bat`, a Mac `.app` is a folder, and the PS4 setup takes
only Elden Ring folders, not `.pkg`. A Switch 2 game's id must not hold its pack's path. "No Android SDK here": the plan's checks run on
the owner's PC too. P16 pointed at a "stores patch" that did not exist. The whole UI section asked for engine badges, a choice of type
before adding, and a settings section per engine: the opposite of one app.

Missing: the agreement and the first setup (P43, P44). A signing key before the first phone test (P41). What the dropped stores left behind
(P40, section 7). What removing the home screens breaks: starts from outside, "back to the running game", settings that lived there.
The things added on the way: `:shell` and its drawn-screen tests, publishing a finished build without building again, the PS4 build's C++
runtime (P08), the side-bar frames (P16b) and the owner's own changes (P45).

