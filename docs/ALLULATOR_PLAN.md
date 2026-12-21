# Allulator plan: Winlator-Ludashi + BananaNative + Elden Native + Machlator

Status: **v3, all questions answered (2026-12-21).** App **Allulator**, package `com.allulator.app`, Android 13+. Test phone: OnePlus 15.

Every fact in sections 1 and 2 was read from the cloned repos at these commits:

| Repo | Commit | Date |
|---|---|---|
| StevenMXZ/Winlator-Ludashi | `88d076d` | 2026-12-13 |
| Raphix91/BananaNative | `1d1f9fb` | 2026-11-05 |
| 0xm3trix/elden-native | `e615918` | 2026-12-20 |
| K1rAQu/Machlator | `9bcc0bd` | 2026-12-21 |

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
Elden Native is built on Banana Native v0.3.54 (`elden-native/BUILDING.md`). Its `runtime/` folder is that whole tree plus Elden's changes.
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
| C2 | **targetSdk.** Winlator runs Wine/Box64 binaries from app data and stays at targetSdk 28 on purpose. The others target 35. | `Winlator-Ludashi/app/build.gradle:221-222` | The merged app is **targetSdk 28**. Then check Switch 2 and macOS under 28 on a device (P16). |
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

## 3. What gets rewritten and what doesn't

You asked to rewrite every class, config and screen. This plan rewrites **the screens and the config layer**. Each engine's runtime classes stay as they are, apart from the surgical collision fixes above. Reasons:
- **JNI.** Native code binds to exact class names: `Java_com_winlator_cmod_core_GPUInformation_*` (`winlator/vulkan.c:308`), `FindClass("com/winlator/cmod/core/AppUtils")` (`vulkan.c:54`), nx loads `libnxhost_<titleId>.so` from `dev.nxnative.android.Native` (`Native.java:23`). Renaming those packages means editing and rebuilding native code across ~180k lines of Java/Kotlin plus the C/C++.
- **Risk.** Rewriting runtime code nobody can test here is exactly how hallucinated bugs get in. Screens and configs can be checked by looking at them. Emulator internals can't.

So:
- **Rewritten:** Home, Add-game flow, Settings hub, per-game screen, per-game settings screens, global settings screens, artwork, the unified game index, app config.
- **Kept, fixed only for collisions:** Wine/X server/Box64/FEX, the nx host + packer, the Machlator runtime, all gameplay activities (`XServerDisplayActivity`, nx `GameActivity`, mac `GameActivity`) and their in-game overlays.

---

## 4. Target architecture

```
:app          new shell, Compose. Home, Add dialog, Settings hub, game sheet, artwork,
              LibraryIndex, AllulatorApp, owns the merged manifest
:core         Engine API, GameRef, process-name constants, path/prefs namespacing helpers
:engine-wine  Winlator-Ludashi as an Android library   (namespace com.winlator.cmod)
:engine-nx    Elden Native runtime as an Android library (namespace dev.nxnative.android)
              Switch 2 games (Banana's + Elden's), PS4 behind -Pps4=true
:engine-mac   Machlator as an Android library          (namespace com.K1rAQu.Machlator)
```

Rules:
- Engines never depend on each other. Only `:app` sees all of them.
- Each engine gets **one new file in its own package**, e.g. `dev.nxnative.android.NxBridge`. It implements `core.Engine`, so it can reach package-private classes like nx's `final class Game` without making them public.

```kotlin
interface Engine {
    val id: EngineId                       // WINDOWS, SWITCH2, PS4, MACOS
    val pickKinds: Set<PickKind>           // FILE, FOLDER, plus extensions (.exe, .nup, .nsp, .pkg, .app, .dmg)
    fun games(ctx: Context): List<GameRef>
    suspend fun import(ctx: Context, pick: Pick, progress: (ImportStep) -> Unit): ImportResult
    fun launch(activity: Activity, game: GameRef)
    fun gameSettings(game: GameRef): List<SettingsSection>
    fun globalSettings(): List<SettingsSection>
    fun remove(ctx: Context, game: GameRef, deleteFiles: Boolean)
}
data class GameRef(val uid: String /* "<engine>:<engineKey>" */, val engine: EngineId,
                   val title: String, val source: String, val lastPlayed: Long, val status: GameStatus)
```

### Configs: one place each, nothing shared between engines
| Layer | Lives in | Examples |
|---|---|---|
| App config | `:app` DataStore | grid/carousel, theme, SteamGridDB key, auto-download art |
| Engine global config | the engine's own (namespaced) store, as today | Winlator containers/components, nx drivers/users, mac drivers/NPU packs |
| Per-game config | the engine's own per-game store, as today | Winlator shortcut `[Extra Data]` (`Shortcut.java:40-130`), nx per-game prefs, mac per-game settings under `GameEntry.id` |

The new screens edit configs **through the bridge** and never invent a new format. Each game process (`:nx_game`, `:mac_game`, the X server) keeps reading exactly what it reads today.

Engine keys used in `GameRef.uid`:
- Windows: path of the shortcut's `.desktop` file
- Switch 2: `Game.orderId()`
- PS4: the game folder
- macOS: `GameEntry.id`

---

## 5. UI spec

**Home has exactly three things:** the games, a **+** button, a **⚙** button. Nothing else on that screen.

- **Grid view:** adaptive columns of 2:3 covers (600x900, the SteamGridDB size Winlator uses), a small engine badge (WIN / NS2 / PS4 / MAC), press and focus states.
- **Carousel view (Switch-like):**
  - Horizontal row of covers. The focused card scales up and lifts with a spring.
  - The focused game's banner fills the background, blurred, and crossfades as you move.
  - The title and engine show under the focused card.
  - Works with D-pad and controller: A = play, Y = game sheet. Light haptic on move. Remembers the last focused game.
- **Switching views:** in Settings › Appearance (keeps Home to three things), with an animated transition that keeps the focused cover in place.
- **+ dialog** (bottom sheet):
  1. Pick a type: **Windows** (.exe), **Switch 2** (folder / .nup / .nsp), **PS4** (folder / .pkg), **macOS** (.app / .dmg).
  2. Pick a **file or folder**. The Android picker result is resolved to a `/storage/...` path, because all three engines use POSIX paths with All-files access.
  3. The engine's own step:
     - Windows: choose the container (default preselected). Drive letter mapping and the `.desktop` file are written the way `FileManagerController.createShortcutDirectly` does it (`FileManagerController.java:704`).
     - Switch 2: verify, then Prepare, with progress.
     - PS4: setup check.
     - macOS: bundle check, or the DMG install.
  4. Artwork downloads automatically. The game appears on Home.
- **Game sheet** (long-press or Y): Play · Change art · Game settings · Remove.
- **⚙ Settings:**
  - General: view, theme, artwork
  - One section per engine: Windows (containers, components, drivers, input controls), Switch 2 (drivers, packs, saves, users), PS4, macOS (drivers, NPU packs, network hosts)
  - About & licenses

### Artwork: same method as Winlator-Ludashi
This is ported from `ShortcutsFragment.java:349-490`:
1. `GET https://www.steamgriddb.com/api/v2/search/autocomplete/{name}` and take the first result's id.
2. `GET /grids/game/{id}?styles=alternate&dimensions=600x900&types=static` for the cover. The banner uses `920x430`, falling back to `460x215`.
3. Download, write to a `.download` temp file, then rename it over the old one, so the old art stays visible until the new art is complete.

Then:
- Art is stored in the app's own folder, keyed by `GameRef.uid`. That avoids clashes between engines.
- The Windows fallback is the exe icon (`ExeIconExtractor`). You can always pick your own image.
- Winlator ships a **hardcoded SteamGridDB key** (`ShortcutsFragment.java:99`) and already supports a custom key (`:381`). See Q5.

---

## 6. Patch plan

Rules for every patch:
- **One concern per patch.** No patch changes two engines' internals.
- Every patch has a **"done when"** check that a machine or you can confirm: CI build, grep/audit gate, unit test, or a short device checklist.
- Claims about engine code cite `file:line`. Anything unconfirmed is a VERIFY step done at the start of the patch.
- The collision audit (P02) runs in CI from the start, so a regression fails the build instead of shipping.

### Phase A: foundation
- **P00 Repo bootstrap.** New repo. The three source trees are vendored at the pinned commits above (Banana for reference only). GPL-3.0 LICENSE + NOTICE for every upstream. *Done when:* a script checks the vendored trees match the pinned commits.
- **P01 Gradle skeleton + CI.** `:app` (empty Compose screen) and `:core`. Version catalog: AGP 8.13.2, Gradle 8.14.x, Kotlin 2.0.21, JDK 17. GitHub Actions on ubuntu-24.04 with SDK 36 and NDKs 29.0 / 28.2 / 26.3. *Done when:* CI produces a debug APK.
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
- **P08 PS4 (optional, per Q2).** Port `prepare_ps4.py` behind `-Pps4=true`, default off.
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
    - `resourcePrefix`: Allulator's resources start with `allulator_`. `:core` sets `resourcePrefix` when it gets resources (P17).
- **P16 DEVICE CHECKPOINT #1.** A temporary debug list opens each engine's *original* home screen. On your phone, each engine has to run a game exactly as its standalone app does, under targetSdk 28:
  - Winlator: imagefs installs under the new app id, a game starts.
  - Switch 2: Prepare and Play.
  - macOS: a game boots.
  - Also check APK size.

  Nothing in Phase D starts until this passes.

  - Built (waiting for the phone):
    - The app's MainActivity is the temporary list: Windows → `com.winlator.cmod.MainActivity`, Switch 2 → `dev.nxnative.android.MainActivity`, macOS → `com.K1rAQu.Machlator.LibraryActivity`.
    - The phone build is the release type, signed with the debug key until P42: 680 MB, libraries stripped (the app sets the engines' `ndkVersion`, without which AGP packed them unstripped, 787 MB).
    - Winlator's Stores buttons are hidden (they opened removed screens). Machlator's Store tab stays until the stores patch; it does not crash.
    - Release lint read the manifest's `tools:node="remove"` entries as activities it cannot instantiate: they carry `tools:ignore="Instantiatable"`.
    - CI builds the release type too, fails on a native library name that is in the APK twice, and uploads `allulator-test-apk`.
    - What to try and what to send back: `docs/DEVICE_CHECK_1.md`.

- **P16b Side-bar frames.** The black bars / pattern / right + guide / right + stats modes of the owner's own standalone builds, in all three engines (`AspectFrameView` in each `engines/<engine>/allulator`).
  - nx's art and words are Elden Ring's, whatever the game. mac's take the game's name and icon.
  - Still to see on the phone: the look, the dock's buttons and the sensors.

### Phase D: the unified core
- **P17 `:core` API + `LibraryIndex`.** Merged list sorted by last played and cached, with unit tests.
  - *Done (P17).* `core/`: `GameRef`, `GameEngine` (what each engine's bridge implements), `SettingsSection` (settings as data, drawn by one screen) and `LibraryIndex`, with 6 unit tests.
  - The interface is blocking, not `suspend`: engines/nx is Java. The app calls it on a worker thread.
  - P16 has not passed yet: no phone was connected. The owner asked for the rest of the plan to go on (2026-12-22), so Phase D starts before the device check. What it finds has to be fixed under the new screens.
- **P18 Bridges, read-only.**
  - Wine: `ContainerManager` → each container's `desktopDir` shortcuts.
  - nx: `Game.load`.
  - mac: `GameLibrary.load`.
  - Unit tests on fixtures.
- **P19 Bridges, launch.**
  - Wine: `XServerDisplayActivity` with `container_id` + `shortcut_path` (`FileManagerController.java:694`).
  - nx: `GameActivity` with `title_id/name/game/pack` (`MainActivity.java:2386`). VERIFY which checks nx's MainActivity runs before that, and run the same ones.
  - mac: v1 opens Machlator's per-game screen with `EXTRA_GAME_ID`, because the launch builds its intent from many per-game settings in `MainActivity.kt:3034`. Direct launch comes in P32.
  - Device checkpoint #2.
- **P20 Bridges, import.**
  - Wine: `createShortcutDirectly` logic.
  - nx: Folders / Nup / Prepare.
  - mac: `MacBundles.inspect` + `GameLibrary.add`, plus `DmgInstaller`.
  - PS4: `Ps4Setup`.
- **P21 Artwork service.** SteamGridDB port, a custom image picker, the exe-icon fallback, and a "not found" memory so it doesn't hammer the API.

### Phase E: the new UI (Compose)
- **P22 Design system.** Dark first, one accent, type scale, spacing, cover card, engine badge, motion tokens.
- **P23 Home shell.** Games + **+** + **⚙**, and an empty state.
- **P24 Grid view.**
- **P25 Carousel view** (spec above).
- **P26 View switch** in Settings with the animated transition.
- **P27 + dialog** (spec above). Device checkpoint #3: add one game of each type from zero.
- **P28 Game sheet.**
- **P29 Settings hub.** General + one entry per engine. Entries first open the engine's existing screens with the shared theme, then get replaced below.
- **P30-P33 Per-game settings rewritten in Compose, one engine per patch:**
  - P30 Windows (`ShortcutEditorV2.kt` is already Compose, so it's restyled and wired in)
  - P31 Switch 2 (`GameSettings.java`, 94 KB)
  - P32 macOS (plus direct launch)
  - P33 PS4
- **P34-P39 Global settings rewritten, one screen per patch:** containers, components, GPU drivers (×3 engines), input controls, saves/users.
- **P40 Remove the old home screens** from the APK. Gameplay activities and in-game overlays stay.

### Phase F: release
- **P41** Signing, versioning, and our own update check (or none).
- **P42** Licenses and source-offer page, release checklist, and the final run of every device checkpoint.

---

## 7. What I can't check from here
- **No phone and no Android SDK in this container.** Builds run in CI, and every device checkpoint (P06, P16, P19, P27, …) needs you to install and test. I'll give an exact checklist each time.
- Winlator's imagefs content under a different app id. The Java side computes every path from `getFilesDir()`. Whether the image itself has paths baked in only shows at runtime (P16).
- Switch 2 and macOS under targetSdk 28. Lowering the target only loosens restrictions, but UI and inset behaviour can change (P16).
- APK size with every Switch 2 host + Winlator's imagefs + Proton. Measured in P06/P16.
- A download URL for the exact Banana v0.3.54 APK that Elden's packer libs come from (P05).

---

## 8. Decisions (all answered 2026-12-21)

| # | Question | Decision |
|---|---|---|
| Q1 | BananaNative | Built from Elden's tree (one Switch 2 engine) |
| Q2 | PS4 | Ported behind `-Pps4=true`, off by default |
| Q3 | Stores | Dropped from v1 |
| Q4 | Android version | Android 13+ (minSdk 33) |
| Q5 | SteamGridDB key | Your own key, pasted in Settings. No embedded key. |
| Q6 | Name / package id | **Allulator** / `com.allulator.app` |
| Q7 | Repo | New private GitHub repo. One branch + PR per patch, CI builds the APK. |
| Q8 | Test phone | OnePlus 15. VERIFY its SoC and GPU at P16 from the readiness screen. |
| Q9 | VR / Quest | VR entry and `XrActivity` removed from the app. Code stays unused. |
