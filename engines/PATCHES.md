# Changes to the vendored trees

`engines/VENDOR.lock` pins each engine at its upstream commit, and `tools/verify_vendor.py` checks the tree as it was
imported (tag `vendor-import`). Every change made to a vendored file after that is listed here, with the patch that
made it, so an upstream update knows what to carry over. New files Allulator adds sit in `engines/<engine>/allulator/`
and are not listed.

| Patch | File | Change | Why |
|---|---|---|---|
| P03 | `mac/android-app/CMakeLists.txt` | `RUNTIME_DIR` is `../runtime`, was `../../runtime` | The path pointed outside the repository. Upstream builds with `tools/build_apk.py`, which swaps `${RUNTIME_DIR}` for the right folder itself, so its CMake build was never run. |
| P04 | `nx/runtime/android/app/build.gradle` | `com.android.library` with no version (the root build's AGP). The applicationId, versionName / versionCode, signing configs and the `apk` copy task are gone. `VERSION_NAME` and `VERSION_CODE` are BuildConfig fields now. | A library has none of those. The launcher reads `BuildConfig.VERSION_NAME` / `VERSION_CODE` in a dozen places. |
| P04 | `nx/.../LogProvider.java`, `MainActivity.java` | The authority is `getPackageName() + ".logs"` at run time (`authority(Context)`, `uri(Context, File)`), was `BuildConfig.APPLICATION_ID + ".logs"`. | A library's BuildConfig has no APPLICATION_ID. The manifest's `${applicationId}.logs` becomes the app's package. |
| P04 | `nx/.../Updater.java` | The "no updates for the PS4 build" check reads `BuildConfig.NX_PS4`, was `APPLICATION_ID.equals("dev.eldennative.android.dual")`. | Same reason. That application id was given exactly when `NX_PS4` is true (`isolatedPs4`). |
| P07 | `wine/app/build.gradle` | `com.android.library` with the root build's AGP, Kotlin and Compose (no buildscript classpath). minSdk 33. No applicationId, targetSdk, version or signing config (the app sets targetSdk 28). `kotlinOptions` became `kotlin { compilerOptions }`. The download tasks find `src/main/assets` and `component-tools.json` from this project's folder, not the root project's. An optional `-PwineFetchDir` gives CMake checked-out copies of the two sources it otherwise downloads from codeload.github.com. | A library build inside Allulator. Kotlin 2.2+ removed `kotlinOptions`. Winlator's root folder was `engines/wine`. Some networks (this session's proxy) refuse GitHub tarballs. |
| P07 | `wine/.../MainActivity.java`, `BigPictureActivity.java` | `switch` on `R.id` became if / else. | A library's R ids are not constants, whatever `android.nonFinalResIds` says. |
| P05 | `nx/.gitignore` | `!/allulator/` added to its allow-list | The file ignores everything it does not list, so Allulator's glue folder has to be listed. |
| P12 | `nx/runtime/android/host/CMakeLists.txt` | `hook_impl` and `main_hook` are built as `libnxhook_impl.so` and `libnxmain_hook.so` (`OUTPUT_NAME`). | engines/wine ships its own, different `libhook_impl.so` and `libmain_hook.so`, and one APK holds one file per name. |
| P12 | `nx/runtime/dm/third_party/libadrenotools/src/driver.cpp`, `src/hook/hook_impl.cpp` | `dlopen` the new names. | adrenotools loads the hook libraries by file name. The PS4 build's `Ps4Hooks.java`, `prepare_ps4.py`, `test_dual_apk.py` and `DualProbe.java` link the PS4 set under those names in a folder of its own (`libps4_*.so` in the APK), so they need no change (P08). |
| P10 | `wine/.../WinlatorApplication.java` | The start-up is `static init(Application)` and the locale check `static configurationChanged(Configuration)`. `onCreate` / `onConfigurationChanged` call them. | The app has one Application (AllulatorApp), which calls them in the processes that run Winlator code. |
| P10 | `nx/.../NxApp.java` | The start-up is `public static init(Application)`. `applyTheme(Activity)` sets the picked theme on one screen (`applyOverrideConfiguration`), was the app-wide `UiModeManager.setApplicationNightMode` at start-up. | One Application for the app. nx's theme setting must not turn Winlator's, Machlator's and Allulator's screens light or dark. |
| P10 | `nx/.../MainActivity.java`, `GameActivity.java`, `CropActivity.java`, `ReadinessActivity.java`, `SelftestActivity.java` | `attachBaseContext` calls `NxApp.applyTheme(this)`. The theme dialog `recreate()`s the screen, was `NxApp.applyTheme`. | Same reason. `FrontendLaunch` shows no screen. |
| P11 | `nx/.../AndroidManifest.xml`, `GameActivity.java`, `ExitWatch.java`, `ReadinessActivity.java`, `StorageUi.java`, `src/ondevice/.../Ondevice.java` | GameActivity runs in `:nx_game`, was `:game`. The checks compare with `GameActivity.PROCESS`. | Machlator's game used `:game` too: a running Mac game would have looked like a running Switch game (C4). |
| P11 | `nx/dm/tools/log_digest.py`, `tests/test_android_gametask.py`, `android/tools/nxctl.sh` | The log digest knows the game by `:game` or `:nx_game` (`GAME_PROC`). The test and `nxctl.sh` use `:nx_game`. | Same. The digest still reads logs of nx's own app. |
| P11 | `mac/android-app/src/main/AndroidManifest.xml`, `GameActivity.kt`, `GameRemoval.kt`, `LibraryActivity.kt`, `MainActivity.kt`, `SavesUi.kt` | GameActivity and GameKeepAliveService run in `:mac_game`, was `:game`. The checks compare with `GameActivity.PROCESS`. | Same. |
| P11 | `mac/tools/thread_sample.py` | Finds `:mac_game` as well as `:game`. | Same. (`tools/qgl_probe/turnip_rt_checks.py` looks for Machlator's own package and is left as it is.) |
| P13 | `wine/app/src/main/AndroidManifest.xml`, `wine/.../UpstreamUpdates.kt` | The FileProvider is `${applicationId}.wine.tileprovider`, was `com.winlator.cmod.tileprovider`. WinlatorFilesProvider is `${applicationId}.wine.files`, was `com.winlator.cmod.core.WinlatorFilesProvider`. The updater's `getUriForFile` uses the new name. | A fixed authority stops Allulator installing beside Winlator (INSTALL_FAILED_CONFLICTING_PROVIDER). Every engine's authorities sit under the app id and the engine's name. |
| P13 | `mac/android-app/src/main/AndroidManifest.xml`, `LogFileProvider.kt`, `SavesDocumentsProvider.kt` | `${applicationId}.mac.logs` / `.mac.saves`, were `com.K1rAQu.Machlator.logs` / `.saves`. `authority(ctx)` gives the same. | Same, beside Machlator. |
| P13 | `nx/.../AndroidManifest.xml`, `LogProvider.java` | `${applicationId}.nx.logs`, was `${applicationId}.logs`. | One naming rule for every engine. |
| P13b | `wine/.../UpstreamUpdates.kt`, `ui/settings/SettingsComposeHost.kt`, `ActionsUpdates.kt`, `StableApkTransfer.kt` | `UpstreamUpdates.ENABLED = false`: `available()` answers null without asking, `show()` returns, Settings has no App updates row and makes no start-up check. | Winlator's releases are another app: installing one would not update Allulator. |
| P13b | `nx/.../Updater.java`, `MainActivity.java`, `UpdateCheck.java`, `ReleasePage.java` | `Updater.ENABLED = false`: `sources()` is empty (no check at start or in Settings), `popup()` does nothing, Settings has no Updates section. | Same. |
| P13b | `mac/.../AppUpdate.kt`, `AppRelease.kt` | `AppUpdate.ENABLED = false`: `supported()` is false and `check()` returns. Settings shows the installed version only. | Same. Under `com.allulator.app` it was already off (`AppRelease.VARIANTS` has no such package); the flag keeps it off whatever the package. |
| P14 | `nx/runtime/android/app/src/main/java/**`, `src/ondevice/java/**` (48 lines in 26 files) | Every `getFilesDir()`, `getCacheDir()`, `getNoBackupFilesDir()` and `getExternalFilesDir(t)` is `NxDirs.files(c)`, `.cache(c)`, `.noBackup(c)`, `.external(c, t)` (`allulator/java/.../NxDirs.java`): nx's `nx` folder of each. A rerun of the substitution on a new upstream: `X.getFilesDir()` → `NxDirs.files(X)`, a bare call → `NxDirs.files(<Class>.this)`, and so on. | Three engines share the app's folders. nx and Machlator both wrote `files/lsfg` and `<external>/logs`, and Machlator's log cleanup would have deleted nx's logs. |
| P14 | `nx/.../Prefs.java`, `HomeEdition.java`, `GameReturn.java` | `getSharedPreferences(NxDirs.PREFS + name, …)`: every nx prefs file is `nx_<name>`. | The prefs folder is shared too. |
| P14 | `nx/runtime/android/app/build.gradle` | `java.srcDirs += '../../../allulator/java'`. | NxDirs. |
| P14 | `nx/dm/tools/tests/test_android_outputs.py`, `test_android_shader_state.py` | Quote the NxDirs calls. | nx's own checks of its source. (Its Android test suite fails the same 27 tests on the untouched upstream tree in this Linux build; no new failure.) |
| P14 | `mac/android-app/src/main/kotlin/**` (43 lines) | Every `X.filesDir`, `X.cacheDir`, `X.getExternalFilesDir(t)` is `X.macFilesDir`, `X.macCacheDir`, `X.macExternalFilesDir(t)` (`allulator/kotlin/.../MacDirs.kt`), plus the bare `filesDir` of `LibraryActivity.kt:1527`. `GameRemoval` guards the app's root as well as Machlator's folder. | Same. |
| P14 | `mac/.../GameLibrary.kt` | Per-game prefs are `machlator_game_<id>`, were `game_<id>`. | Same: every other Machlator prefs file already starts with `machlator_`. |
| P14 | `wine/.../core/FileUtils.java`, `ContentsFragment.java`, `storage/StorageRepository.kt` | Clearing the app's cache (`FileUtils.clearCache`, the Storage page's cache entry) leaves the `nx` and `mac` folders (`FileUtils.OTHER_ENGINE_DIRS`). | Winlator empties the whole cache folder, which would take the other engines' caches with it (a running Prepare's TMPDIR, Machlator's download journals). |
| P14 | `wine/.../BigPictureActivity.java` | Line ends are CRLF again. | P07's edit had written the file with LF, so its diff showed every line. |
| P15 | `nx/.../res/drawable/ic_settings.xml`, `ic_launcher_monochrome.xml` (moved), `values/colors.xml`, `mipmap-anydpi-v26/*`, `drawable/ic_launcher_legacy_bg.xml`, `src/variant-test/res/drawable/ic_launcher_badge.xml`, `MainActivity.java`, `EldenHome.java`, `Ui.java` | `nx_ic_settings`, `nx_ic_launcher_monochrome`, `nx_ic_launcher_background`, were `ic_settings`, `ic_launcher_monochrome`, `ic_launcher_background`. | The same names in Winlator and Machlator replaced nx's: Home's crest (EldenHome) showed Machlator's icon, and nx's settings icon and a UI colour came from Winlator. |
| P15 | `mac/.../res/values/themes.xml`, `drawable/dialog_bg.xml` | `mac_ui_accent`, `mac_ui_surface`, were `ui_accent`, `ui_surface`. | Winlator's `ui_accent` / `ui_surface` (other colours) replaced Machlator's. |
| P15 | `mac/.../res/values*/strings.xml` and the Kotlin files that use them (since P67) | 37 texts are called `mac_*`. | Machlator keeps its texts as resources now, and these had the names of Winlator's or nx's. `tools/audit.py` finds the next ones. |
| P16 | `wine/.../ui/library/BitmapComposeCompat.kt`, `LibraryComposeHost.kt`, `ui/settings/SettingsComposeHost.kt`, `wine/app/build.gradle` | The Stores entries (Add games › Stores, the library menu's Manage stores, Settings › Stores) and the Steam service's start depend on `AllulatorFlags.STORES` (`allulator/java/.../AllulatorFlags.kt`), which is false. `java.srcDir("../allulator/java")`. | Q3: no stores in v1. The app's manifest removes those screens, so their buttons would crash. |
| P16b | `wine/.../XServerDisplayActivity.java`, `ui/ModernSidebarHost.kt` | The frame view over the X server view, its place and mode (`aspectFrameMode` of the shortcut or container, pref `aspect_frame_mode`), and its four chips in the sidebar's screen page. Stretched full screen and a frame exclude each other. | What fills the bars beside a fitted picture: black, a pattern, or the picture at the right edge with a left dock (guide and buttons, or live readings). The dock is `AspectFrameView` in `allulator/`. |
| P16b | `wine/.../widget/TouchpadView.java`, `XServerRendererView.java`, `VulkanXServerView.java`, `XServerView.java`, `NativeX11View.java` | The touchpad follows the moved picture (`setDockShiftX`) and hands taps on the dock's buttons on. The renderers report their frames (`setFrameListener`); NativeX11View counts them with its HUD off too. | The dock's buttons and its fps. |
| P16b | `wine/.../core/AppUtils.java` | `hideSystemUI` lets the window reach under the display cutout. | Without it a strip beside the frame stays empty on the camera side. |
| P16b | `nx/.../GameActivity.java`, `TouchControls.java`, `Prefs.java`, `GameSettings.java`, `SidePanel.java` | The frame view over the game, `aspect_frame` per game (Game settings › Side bars, the panel, Reset to defaults). A docked mode places the picture right (`effectivePlaceX`), and the dock's buttons take taps no control is under. A frame turns Stretch off. | What fills the bars beside a fitted picture: black, a pattern, or the picture at the right edge with a left dock (guide and buttons, or live readings). The dock is `AspectFrameView` in `allulator/`. |
| P16b | `nx/.../Overlay.java` | `snapshot()` gives the readings as numbers, with battery volts and watts. The temperature zones are read only while a dock is shown. The movable HUD is hidden meanwhile. | The dock shows them. |
| P16b | `nx/.../res/values*/strings.xml` | `game_aspect_frame`, `game_aspect_frame_note`, `arr_aspect_frame`, `arr_aspect_frame_short`, in every language (machine translated). | nx's language check wants every key in every language. |
| P16b | `mac/.../GameActivity.kt` | The frame view over the surface, which moves right in a docked mode. The dock's Pause takes the game's focus (`applyGameFocus`), Clean hides the HUD. `readDockSensors` (DDR, shell, battery power, clock caps) runs only in a docked mode. Right + Stats hides the HUD card while the dock is on screen. | What fills the bars beside a fitted picture: black, a pattern, or the picture at the right edge with a left dock (guide and buttons, or live readings). The dock is `AspectFrameView` in `allulator/`. |
| P16b | `mac/.../LiveSettings.kt`, `OverlayModel.kt`, `OverlayTuningPages.kt`, `GameSettingsPanel.kt`, `MainActivity.kt` | `sideBarMode` (`side_bars` in the game's live settings), its row in the in-game panel and in the launcher's Picture page. | Same. |
| P08 | `nx/runtime/android/app/build.gradle` | `-Pps4=true` takes the PS4 stage from `.deps/ps4/dual-stage`, which `nx/allulator/make_ps4_stage.py` makes. | Elden Native builds its PS4 edition with `build-standalone.py --dual`, on Windows only. Off by default (Q2). |
| P08 | `nx/.../src/dual/java/**/Ps4Overlay.java`, `Ps4Touch.java`, `Ps4Environment.java` | Preferences `nx_ps4_launcher`, was `ps4_launcher`. Files in `<external>/files/nx/ps4`, was `/ps4`. | P14's rule: nx keeps to its own folder and prefix. |
| P08 | `wine/app/build.gradle` | A build with `-Pps4=true` leaves Winlator's `libc++_shared.so` out. | One APK holds one, and the PS4 libraries need a newer one (`std::__hash_memory`). |
| P15 | `wine/app/src/main/res/values-en/strings.xml`, `values-pt-rBR/strings.xml` | No `app_name`. | A copy with a language beats the app's plain one, so phones in English or Portuguese showed the installed app as "Winlator". |
| P45 | `nx/.../GameActivity.java` | Highest refresh rate and Android's game state through `DisplayMode` (new, in `nx/allulator`); `onTrimMemory` gives idle scratch memory back. | The owner's changes for their phone (BananaNative-OP15, elden-native). |
| P45 | `nx/.../Rumble.java` | A controller with two motors or more has all of them driven. | Only its first motor ran. |
| P45 | `nx/.../cpp/nxlaunch.c`, `Native.java` | Fast cores: the replay thread has a core of its own, and moves to a middle core while the fast ones are held down by heat. Two JNI calls: `trimMemory`, `gpuFloorSet`. | Owner's change. |
| P45 | `nx/runtime/android/host/CMakeLists.txt` | `-O3` for the replay and `hle_nvn.c`, `-O2` for `hle_thread.c`, ThinLTO in release builds. | Owner's change: speed. |
| P45 | `nx/runtime/dm/gfx/vk_android/vka_dev.c`, `vka_perf.c`, `vka_enc.c`, `vka_present.c`, `vka.h`, `vk_android.h` | Heat relief: the GPU clock floor goes down with the chip's temperature, and the encoder stops spinning. Elden Ring's load floor of 0.30 still applies on a cool phone. `nxhost_trim_memory` and `nxhost_gpu_floor_set` are exported. | Owner's change. In the owner's trees the two were not exported, so the calls did nothing. P70 changed two of these: the encoder and the floor. |
| P45 | `nx/runtime/dm/gfx/vk_android/vka_pso.c`, `vka_psogate.h`, `vka_ahead.h` (new), `vka_draw.c`, `vka_tex.c`, `vka_auto.h` | Shaders built in the background, and ahead of their first draw (off by default); an unchanged pipeline cache is not written again; pending writes looked up by interval; the Qualcomm push descriptor fix. | Owner's change: fewer stops. `DM_VK_RD_GWADDR` and `DM_VK_RD_GWLOC` are left out: the first skipped a check that no caller makes. |
| P45 | `nx/runtime/dm/gfx/vk_android/vka_mem.c`, `vka_place.h`, `vka_exec.c`, `vka_worker.c`, `vka_qsched.h`, `vka_shader.c`, `vka_spvpatch.c`, `vka_spvpatch.h`, `vka_memu.c`, `vka_memu.h`, `vka_memu_draw.inc` | Memory given back on a worker thread, the depth pass split at every n-th report, NaN colours written as 0, mesh records copied before the draw. | Ocarina of Time: white mist, white frames, walls and trees that vanish. |
| P45 | `nx/runtime/dm/games/game.py`, `README.md`, `0400486024DEC000/game.tsv`, `0400486024DEC000/README.md`, `nx/runtime/dm/tools/docs_patches.py` | Keys `occlusion_split_every`, `pool_giveback`, `fs_nan_zero`, and Ocarina's rows. | The fixes above are switched on per game. The shader chain does not change: prepared packs stay valid. |
| P45 | `nx/runtime/dm/host/tests/*`, `nx/runtime/docs/env_switches.tsv`, `advanced_settings.tsv` | The owner's tests for the above, and the new switches listed. | |
| P40 | `wine/app/build.gradle` | Takes our tests from `wine/allulator/test`. | |
| P40 | `wine/.../SettingsFragment.java`, `xenvironment/ImageFsInstaller.java` | `resetEmulatorsVersion(Context)`; `installBlocking`: the same installation with a plain Context, without Goldberg, and it fails when Wine does. | Allulator's own setup has no Winlator screen to run in. A broken-off setup starts over. |
| P40 | `wine/.../XServerDisplayActivity.java`, `services/NotificationService.java` | One notification, from the service, with Allulator's name, that leads back to the app. The in-game controls button opens the layout's editor. | They named and opened Winlator's own screens, which the app no longer has. |
| P40 | `wine/.../XServerDisplayActivity.java`, `widget/NativeX11View.java`, `container/Shortcut.java` | Refresh rate, side bars and overlay follow the app's settings when the game has none of its own. | One setting for all games. |
| P40 | `wine/.../container/Shortcut.java` | The path is read after the wine command itself. | A folder with "wine " in its name broke it. |
| P40 | `wine/.../contents/ContentsManager.java` | A package writes only into its own folder. | A picked `.wcp` could overwrite the app's files. |
| P45 | `wine/.../XServerDisplayActivity.java`, `winhandler/WinHandler.java` | Highest refresh rate and Android's game state through `core/DisplayMode` (new, in `wine/allulator`); both motors of a controller in one effect. | The owner's changes (Winlator-Ludashi): the second motor cancelled the first. |
| P40 | `mac/.../LiveSettings.kt` | Overlay, screen rate and side bars follow the app's settings until the game has its own. | One setting for all games. |
| P40 | `mac/.../GameActivity.kt`, `RunningGameNotice.kt`, `GameRecorder.kt`, `OverlayPages.kt`, `OverlayTuningPages.kt`, `ControlsEditor.kt`, `mac/tests/test_library/LauncherLogicTest.kt` | Texts name Allulator and its settings, films go to `Movies/Allulator`. The screen rate is left alone unless it is asked for. | They sent people to Machlator's launcher. |
| P40 | `mac/.../MainActivity.kt` (`Relaunch`), `AndroidManifest.xml` | A game that starts another program goes through `RelaunchActivity` (new, invisible, in `mac/allulator`). | Machlator's game page did it; the app no longer has that page. |
| P40 | `mac/.../L10n.kt`, `DmgInstallUi.kt`, `GameLibrary.kt` | `english()`; an installation never writes over something else; the library's file is replaced with `Files.move`. | The app speaks English; the last one also works where the tests run. |
| P45 | `mac/runtime/game/game_runner.cpp` | On Turnip, fences that another one already covers are dropped from the shaders. `MACHLATOR_SG_FENCE_DROP=0` turns it off. | The owner's change (Machlator): speed on Adreno. Since P67 it is Machlator's own code that drops them, off there unless it is asked for. |
| P45 | `mac/runtime/graphics/metal/air_lower_builtins.cpp` | Loops whose guard is one block earlier are recognised too. | Owner's change. |
| P45 | `mac/runtime/graphics/metal/metal_runtime_rec_cmd_buffer.inl`, `metal_runtime_rec_draw_dispatch.inl`, `metal_runtime_setup_register.inl`, `metal_runtime_submit_commit.inl` | The CPU is named once, at a command buffer's start, not before every dispatch (`MACHLATOR_HOST_PROLOGUE=1`: as before). Compute encoders in a row share one flush. One barrier fewer at an ordinary commit. | Owner's change. If a Mac game flickers, look here first. |
| P45 | `mac/runtime/graphics/metal/metal_runtime_diag_ui_audit.inl` | The interface check runs on the Adreno 840 only with its marker file. | It costs frames. |
| P45 | `mac/runtime/graphics/vulkan/perf_hint.cpp`, `perf_hint.hpp`, `mac/.../cpp/jni_bridge.cpp`, `MachlatorJni.kt`, `GameActivity.kt` | The phone's own sensors count while Android's heat forecast is below 0.1. The overlay also shows the heat of RAM and case, and the battery's watts. | Owner's change: OxygenOS answers 0.00 to 0.07 at 95 degrees. |
| P40 | `nx/runtime/android/app/build.gradle` | Takes our tests from `nx/allulator/test`, with what they need. | |
| P40 | `nx/.../GameReturn.java`, `FrontendLaunch.java`, `src/ondevice/.../PackService.java`, `LayerService.java` | "Home" is the app's launcher activity; the notifications carry a gamepad. | They opened nx's own home, which the app no longer has. The icon was a banana. |
| P40 | `nx/.../Prefs.java`, `HudLayout.java` | Overlay and side bars follow the app's settings until the game has its own. | One setting for all games. |
| P40 | `nx/.../Signer.java`, `GameActivity.java`, `res/values*/strings.xml` | Texts that name the app say Allulator. | |
| P45 | `nx/.../Prefs.java` | The fast cores are on by default. | As in the owner's build. |
| P40 | `wine/.../services/NotificationService.java` | `createChannel`, called when Home first shows. | With targetSdk 28 Android asks about notifications at the first channel. |
| P46 | `wine/app/src/main/AndroidManifest.xml`, `WinlatorApplication.java`, `XServerDisplayActivity.java`, `core/ContainerSessionGate.java`, `services/NotificationService.java` | A game runs in a process of its own (`:win_game`), and only that one ends with it (`GameProcess`, new, in `wine/allulator`). The two processes share the container's lock. "Exit" in the notification ends the game as its menu does. | Leaving a game restarted the whole app. |
| P46 | `wine/.../XServerDisplayActivity.java` | `GameWatch` (new) looks whether the game's program really runs, and says what is missing when it does not. | A game that did not start was a black screen without a word. |
| P46 | `wine/.../XServerDisplayActivity.java`, `contentdialog/DXVKConfigDialog.java` | "Keep the phone cooler" (`WineCool`, new): a lower refresh rate, and `lowDetail` for DXVK. Off by default. | Heat. |
| P46 | `wine/.../XServerDisplayActivity.java`, `widget/NativeX11View.java`, `core/ProcessHelper.java` | With a frame limit of 60 or less the screen runs at the lowest rate that fits it (`WineCool.hertz`), was always the highest. `WineThreads` (new) keeps a game off the fastest cores while it holds its limit without them; `ProcessHelper` declares the two calls in `process_helper.c` for it. | Heat: a phone that is asked for 165 Hz keeps its fastest cores at their highest speed. |
| P46 | `wine/.../core/GameSaveManager.java` | `restore(Shortcut, File)`: any copy of the saves, not only the latest. | The app lists all of them. |
| P46 | `wine/.../core/ProcessHelper.java` | The other engines' programs are not taken for Wine's. | They work with files called "exefs" and the like, and were stopped with a Windows game. |
| P46 | `wine/.../XServerDisplayActivity.java`, `widget/InputControlsView.java` | The switch that hides the touch buttons while a controller is used works. Off by default. | Two constants had turned it off. |
| P46 | `wine/.../xenvironment/components/SysVSharedMemoryComponent.java` | Can be stopped before it was started. | "Cancel" while a game was starting ended in a crash. |
| P16b | `wine/.../XServerDisplayActivity.java`, `widget/WinlatorHUD.java` | The numbers over the game start beside the dock, not on it. The dock's title is the game's name (also in `nx/.../GameActivity.java`). | They covered the dock's title. |
| P16b | `wine/.../XServerDisplayActivity.java`, `nx/.../GameActivity.java`, `mac/.../GameActivity.kt` | The bars beside the picture are drawn by one view for all engines (`SideView` and `SideArt`, new, in `ui`); the engines give it the game's name, icon and readings (`setGameIcon`, `setGame`, `updateStats`). The mac game no longer listens for the camera's place: the view asks for it itself. | They look like the app and like the game's platform, with the app's own icons. |
| P50 | `wine/app/build.gradle`, `wine/.../XServerDisplayActivity.java` | The menu over a game is the app's own (`GameMenu` of `:ui`, filled by `WineMenu`, new) instead of Winlator's drawer. | One menu for every engine, and a controller works it. |
| P51 | `wine/.../XServerDisplayActivity.java`, `inputcontrols/ExternalController.java`, `winhandler/WinHandler.java` | Buttons, sticks, dead zone and rumble as they are set once for every game (`Pads` of `:core`). A trigger that is only a key works. | One page of controller settings. |
| P52 | `wine/.../services/NotificationService.java` | The notification opens the app's window by its name (`AppWindow` of `:core`), not by its launcher entry. | The launcher entry changes with the colour of the icon. |
| P48 | `mac/android-app/src/main/AndroidManifest.xml` | `.LayoutActivity` (a layout is edited without the game) and `.InstallService` (an installation goes on with the app closed), both new, in `mac/allulator`. | Machlator had them in its own launcher. |
| P48 | `mac/.../GameActivity.kt` | The picture goes to all edges of the screen. | With targetSdk 28 it began beside the camera. |
| P50 | `mac/.../GameActivity.kt` | The menu over a game is the app's own (`GameMenu`, filled by `MacMenu`, new) instead of `GameSettingsPanel`. Back opens it. "Panel side" is gone with the panel. | One menu for every engine. |
| P51 | `mac/.../GameActivity.kt`, `PhysicalGamepad.kt`, `Rumble.kt` | Buttons, sticks, dead zone and rumble as they are set once for every game (`Pads`). | One page of controller settings. |
| P47 | `nx/.../Prefs.java`, `PadMapUi.java`, `GameActivity.java` | "Controller buttons" has a fourth choice, all four by label (`PadButtons`, new, in `nx/allulator`). | An Xbox controller works as it is printed, in one setting. |
| P47 | `nx/runtime/dm/host/android/input_android.c`, `input_android.h`, `nx/runtime/dm/host/hle_hid.c`, `nx/runtime/docs/env_switches.tsv` | `DM_PAD_LABELLED`, `DM_PAD_MAP` and `DM_PAD_DEADZONE` can change while the game runs (`nxhost_input_env`, an `env` line of the control file). | They needed a new start. The pictures of the buttons in the game still do. |
| P50 | `nx/runtime/android/app/build.gradle`, `nx/.../GameActivity.java`, `SidePanel.java`, `HudLayout.java`, `TouchControls.java`, `nx/runtime/dm/tools/tests/test_android_padpanel.py`, `test_android_settings_slim.py` | The menu over a game is the app's own (`GameMenu`, filled by `NxMenu`, new) instead of `SidePanel`. The controls and the overlay give it their values. nx's own tests look for the new menu. | One menu for every engine. |
| P51 | `nx/.../GameActivity.java`, `Prefs.java`, `Rumble.java` | Buttons, sticks, dead zone and rumble as they are set once for every game (`Pads`). A game's own button map comes after them. | One page of controller settings. |
| P08 | (withdrawn) | The PS4 stage and its check are deleted, and nothing passes `-Pps4=true` any more. The lines of the P08 rows above are still in the engines' build files and do nothing. | The owner's decision: PS4 is not supported. |
| P45 | `nx/runtime/dm/gfx/vk_android/vka_abi_compat.h`, `vka_bind.c`, `vka_memu_draw.inc` | The shader libraries of Banana Native (ABI `2059ca1e9d54`) are played too. The one kind of binding they have and Elden Native's have not (24) is filled as Banana Native does it. | Prepared data from Banana Native was refused, and the game ran on a black screen with sound. The two formats differ in nothing else (`git diff` of the two ABI headers). |
| P47 | `nx/.../src/ondevice/.../PackService.java`, `Job.java` | Preparing a game waits while a game of any platform is on the screen, and goes on after it. | It took more than three cores from the game that was played, and made the phone hot. |
| P51 | `nx/runtime/dm/host/pad_join.h`, `nx/.../CtrlScreen.java`, `nx/runtime/dm/host/tests/t_hid.c` | In a game for one player, A or B on another controller makes that one player 1. | A controller that was only connected kept the game, and the one in the hand did nothing: with an Xbox controller, A is where B is on a Switch, and that cancelled the screen each time. |
| P45 | `nx/.../GameActivity.java` | A game's screen that Android makes again without its game takes the next start, or goes home. | "null is running", and no Switch 2 game started any more until that screen was closed by hand. |
| P43 | `nx/.../Sundial.java` | The label over a game says Allulator and its version. | It said Elden Native 0.30, which is the engine and stays named in the credits. |
| P51 | `wine/.../winhandler/WinHandler.java` | A controller becomes a player when it is really used: a button, a trigger or a clear push of a stick. | The trembling stick of a controller on the table took player 1, and the one in the hand did nothing in the game. |
| P51 | `wine/.../winhandler/WinHandler.java`, `nx/.../Rumble.java`, `mac/.../Rumble.kt` | A game's vibration is offered to `PadFeel` (new, in `:core`) before Android's vibrators get it. In nx each player's controller is remembered for that. | The fine vibration of a PlayStation controller on the cable is sound, and Android has no vibrator for it. |
| P60 | `nx/.../TouchControls.java` | Until the player chooses, the touch buttons fit the game: Elden Ring has the phone-game kind with its pictures and places (`MobileArtwork`, `mobileLayout`), every other game the controller with two sticks. The phone-game kind can still be chosen for all games. Outside Elden Ring it is drawn plainly and laid out like a controller (`phoneLayout`), and what the player moves is kept apart (`phone_<screen>`). | The kind made for Elden Ring was the default of every game: a sword for R, a flask for Y, a large R where A belongs, no right stick, and a swipe that took the touches a game's own touchscreen should get. |
| P61 | `nx/runtime/dm/host/loader.c` | `elden_pools`: Elden Ring gets its own split of the graphics memory back at launch (2176 and 512 MiB). The prepared data keeps Elden Native's cut (896 and 1792). `DM_ER_TEXTURE_CLASS=0` keeps the cut, for a test. | Since P59 textures report their real class and go to the pool that cut makes small. It ran full while a save loaded, and the game crashed. |
| P61 | `nx/.../TouchControls.java`, `nx/runtime/dm/tools/tests/test_android_touch_hidden.py` | In the editor every button is moved and sized by itself, in the controller layout too (`own@<screen>`); "Groups" moves them together as before. A tap chooses a button, then Smaller, Bigger or Hide. What was dragged past the edge comes back at once, and a button under the editor's own can be dragged away. | Only groups could be moved there, a tap hid the button, and nothing said that a pinch changes the size. |
| P61 | `nx/runtime/dm/gfx/vk_android/vka_dev.c`, `vka_pace.h`, `nx/runtime/dm/host/tests/t_android_pace.c` | Heat relief (P45): the CPU clock limit counts as heat only where the chip's temperature cannot be read. | A OnePlus 15 limits its cores at 50 degrees too. The GPU clock was let go, and one frame in five was late at a limit of 30. |
| P62 | `retro/armsx2/platforms/android/app/src/main/cpp/CMakeLists.txt` | Allulator's own: it builds the libretro core (`pcsx2-libretro`) as `libps2core.so`. Upstream's builds its app (`libemucore.so`), asks git for the version and downloads librashader. The version is written in it: 3.1. | The app has one window for all consoles. Allulator's git tags are not ARMSX2's versions, and saved states carry the version. |
| P62 | `retro/armsx2/pcsx2/GS/Renderers/Vulkan/VKLibretro.cpp`, `VKLibretro.h`, `retro/armsx2/pcsx2-libretro/Main.cpp` | `UseFrontendLoader`: Vulkan's functions come from the loader that the libretro front hands over. It opened the phone's `libvulkan.so` by itself. | A GPU driver that was added in the app counts in PlayStation 2 games too. |
| P62 | `retro/swanstation/src/common/cd_image.cpp`, `cd_image_bin.cpp` | An `.iso` with plain sectors of 2048 bytes is read as such a disc. | It was taken for one with raw sectors, and nothing in it was found. |
| P62 | `retro/vita3k/CMakeLists.txt`, `external/CMakeLists.txt`, `external/ffmpeg/CMakeLists.txt`, `vita3k/CMakeLists.txt` | Only the library for Android is built, as `libvitacore.so`, from what is here: no desktop app, no tests, no question to git. OpenSSL, curl and zlib come from `allulator/cores/vita/libs.py`, FFmpeg's archive is checked against its SHA-256. `allulator/cores/vita/packages` stands in for `psvpfstools` and `zrif` and says "failed". `allulator/cores/vita/native/allulator.cpp` is in the place of `input_overlay.cpp`. | One app, and a build that gives the same each time. The two left out have no licence, so they may not be shipped: encrypted packages cannot be installed. |
| P62 | `retro/vita3k/vita3k/app/src/app_init.cpp`, `vita3k/android/jni/native_bootstrap.cpp` | The core's shaders and icons are read from `assets/vita`. | The other engines have assets too, and two of them could have the same name. |
| P62 | `retro/vita3k/vita3k/renderer/src/renderer.cpp` | The core's own "Resume / Exit" screen is not drawn over a paused game. | The shared menu is there. The core would show its screen under it. |
| P62 | `retro/vita3k/vita3k/util/src/android_driver.cpp`, `vita3k/android/jni/native_drivers.cpp` | Added GPU drivers are looked for in `files/retro/drivers` and opened with `libnxadreno.so`. | One store and one loader for all consoles. Its own loader asks for `libhook_impl.so` and `libmain_hook.so`, which are the Windows engine's in this app. |
| P63 | `retro/azahar/CMakeLists.txt`, `CMakeModules/GenerateBuildInfo.cmake`, `retro/dolphin/CMakeLists.txt`, `retro/mgba/CMakeLists.txt` | They build with CMake 3.22 and ask git nothing. Azahar's version is written in it: 2127.1.1. | One CMake for the whole app, and a build that gives the same each time. |
| P63 | `retro/azahar/src/citra_libretro/input/input_factory.cpp`, `retro/mgba/src/platform/libretro/libretro.c` | The directions of the tilt are the phone's. | Tilting the phone moved the game the other way, or along another side. |
| P63 | `retro/azahar/src/common/error.cpp` | Android's own `strerror_r` is used. | It was taken for the one of another system, and did not compile. |
| P63 | `retro/dolphin/Source/Core/Core/IOS/IOSC.cpp` | The Wii's keys are zeros. | They are Nintendo's, and nobody may ship them. GameCube games need none. |
| P63 | `retro/dolphin/Source/Core/Core/DSP/DSPCaptureLogger.h`, `Source/Core/DiscIO/VolumeWad.h` | Each includes the header whose class it holds. | They did not compile with the C++ library of the NDK. |
| P71 | `retro/dolphin/Externals/mGBA/CMakeLists.txt` | mGBA is taken from `.FetchContent/mgba` in the repository. | Since 2612 Dolphin downloads it with git while it builds. The lock pins its commit. |
| P63 | `retro/dolphin/Source/Android/jni/CMakeLists.txt` | It no longer copies `Data/Sys` into `Source/Android/app`. | The app packs that folder itself, and the copy of 2,172 files lay among the sources. |
| P63 | `retro/melonds-ds/src/libretro/message/error.cpp` | The screen that says why a game could not start has no name of an engine on it. | The person sees Allulator, not its engines. |
| P63 | `retro/mupen64plus-next/libretro/libretro.c` | A game that could not begin, or ended by itself, is told to the host. With the exact way to draw it says what the phone lacks. | The core went on with a thread that was gone, and Allulator closed. |

## The console cores in `retro` (P62, P63)

`retro/swanstation`, `retro/armsx2`, `retro/ppsspp` and `retro/vita3k` (P62), `retro/mgba`, `retro/melonds-ds`, `retro/mupen64plus-next`, `retro/dolphin` and `retro/azahar` (P63) came after the import, and only with the files that their builds need, their licence texts and what they read
at run time: about 25,000 files. Azahar's `default_keys.h` (Nintendo's keys) is not among them. `retro/allulator/tools/vendor.py` picks them (it asks ninja and CMake what they read) and writes the lock's `cores`.
Every file but those above is upstream's, byte for byte; `tools/verify_vendor.py --upstream` compares each one with the pinned commits.
For a new version of a core: check out its commit with the submodules, carry the rows above over, build it once, run `vendor.py`, then `retro/allulator/tools/options.py` for its settings. The PS Vita's settings (`options_vita.json`) are written by hand from the fields of its `EmulatorConfig.kt`; a test compares the two.

## Banana Native r0.4.0-preview in `nx/runtime` (P59)

`engines/VENDOR.lock` names it under nx's `merged`. It is a three-way merge of `nx/runtime`: base Banana Native v0.3.54 (`41b24b4`), ours (Elden Native 0.30 on
that base, with the rows above), theirs r0.4.0-preview (`3b3805f`). To see what is ours after it: `git diff --no-index <a checkout of r0.4.0-preview> engines/nx/runtime`.
P69 and P71 have merged what came after it.

| File | Ours stays | Theirs replaces ours |
|---|---|---|
| `dm/gfx/vk_android/vka_draw.c` | Elden Ring's passes (`er_plan`, the colour count, `er_trace_images`), P45's late peek at the memory, "this draw lacks a pass" | Whether two draws have the same targets is asked by the images' serial numbers (`rt_key`). `DM_ER_RT_SERIAL`, which did this for Elden Ring, is gone. The barrier at a pass's end is theirs, narrower. |
| `dm/gfx/vk_android/vka_tex.c` | The placeholder for a texture that is not there, the two extra ranges of the write log | The set of ranges the GPU still writes. The switch keeps its name, `DM_VK_RD_GWBOX`. |
| `dm/gfx/vk_android/vka_pso.c`, `vka_psogate.h` | A pipeline job stays in the queue until the gate has room, and a draw that must wait for it takes it from there. One whose wait ran out counts at the gate. The cache file is written only when it changed. | How long a draw waits for its pipeline, and what a thread that waited too long does |
| `dm/gfx/vk_android/vka_pso.c` | | A library of an older format may not draw tessellated patches in theirs. Here it may when the draw's own mode is patched in, as Elden Ring's are. |
| `dm/gfx/vk_android/vka_exec.c` | Elden Ring's cumulative sample counter, 12 submission slots to start with (`DM_VK_SUBMIT_DEPTH`) | The slots after the start (8 to 64, `DM_VK_SUB_SLOTS`), the bookkeeping of the sample counts |
| `dm/gfx/vk_android/vka_framegen.c`, `vka_present.c` | ZeroFG and the Hexagon path | The order of the steps, the picture without the interface, their own engine from motion vectors (`DM_FG_ENGINE=mv`) |
| `dm/gfx/vk_android/vka_bind.c`, `vka_memu_draw.inc` | | The binding of P45 (24) under their name, and handles as the game bound them |
| `dm/gfx/vk_android/vka_shader.c`, `vka_spvpatch.c` | Everything | |
| `../build-standalone.py` | | The release the packer comes from is `banana-native-0.4.0-preview.apk`. |
| `dm/gfx/nvn/hle_nvn.c` | `DM_ER_TEXTURE_CLASS`, for a test | A texture says its real storage class. Ours always said 0. |
| `dm/games/0400F5802371E000` | Elden Ring's cheats, buttons, memory hints, and the frame limit that can be changed in play | The list of its shaders (2 more), and `fps_target 60`: the game aims for 60 for everyone. "Aim for 60 fps" in our settings is on by default and turns that off (`GameActivity.settingsEnv`, `Prefs.elden60`). `geo_pairs.tsv` held a header only and is gone. |
| `dm/games/game.py`, `android/host/catalog.py` | `fs_nan_zero`, now also in the catalog of all games | `pool_giveback` was in both |
| `dm/gfx/tools/shader_split.py` | `er_decode` (our `liber_dcx.so`) and the limits on sizes | The rest: their readers cover Elden Ring's archives |
| `dm/tools/docs_patches.py`, `docs/*.tsv`, `docs/agents/game-patches.md` | Our switches and rows | Made again with their tools |
| `android/app/build.gradle`, `android/**/CMakeLists.txt` | A library, SDK 36, NDK 28.2, CMake 3.22.1, the `libnx*` hook names (P04, P12) | One `libnxhost.so` and `libnxlaunch.so` for all games. `scripts/fetch_online_deps.py` has to run before CMake. |
| `android/app/src/main/AndroidManifest.xml` | `:nx_game`, also for their two new screens and services, `${applicationId}.nx.logs`, nothing exported | `GameKeepAlive`, `SecondScreenActivity`. `.NxRelaunch` is Allulator's (`nx/allulator`): it starts the next program of a game of several. |
| `AppStorage.java`, `AlbumExport.java`, `GamesFolders.java`, `ProgramSwitch.java`, `LayerService.java`, `PackQueue.java`, `PackService.java` | Folders and settings through `NxDirs` (P14), in their new code too | |
| `PackService.java`, `Job.java` | Preparing waits while any game is on the screen and goes on by itself (P47) | The queue of games to prepare, the waits for heat and memory |
| `GameActivity.java`, `SidePanel.java`, `HudLayout.java`, `Overlay.java`, `TouchControls.java` | The app's menu over a game (P50), our numbers over the game, now set for each game | The look of the touch buttons for each game |
| `AdvancedSettings.java` | The settings file is opened once for the whole table, not once for each of its thousand rows. | |
| `Lsfg.java` | ZeroFG | Frame generation set for each game, with ZeroFG as its fourth choice |
| `MainActivity.java`, `GameSettings.java` | Our icons. `CheatsUi` is not here: `NxCheats` (`nx/allulator`) is the app's own page for the same files. | Their new rows. The app shows them in its own settings (`NxGameSettings`, `NxAppSettings`, `NxFolders`, `NxGifts`, `NxSavesFolder`). |
| `Cheats.java` | `installText`: the list that comes with the app can be an asset, not only a file | Everything else: own files, their export and import |
| `GameActivity.java` (`cheatsEnv`) | The list comes from the app or the prepared data (`NxCheats.shipped`) | Own files are joined to it |
| `Updater.java`, `UpdateCheck.java` | Off (P13b) | They read the new names of releases |
| `Nup.java`, `AlbumFiles.java` | Both sides' checks. Pictures go to a folder called Allulator. | |

## Banana Native of 25 December 2026 in `nx/runtime` (P69)

A three-way merge on top of the one above: base r0.4.0-preview (`3b3805f`), ours, theirs the branch `android` at `ae54055`. There is no release of it yet. To see what is
ours after it: `git diff --no-index <a checkout of ae54055> engines/nx/runtime`. For the next one, merge again with `ae54055` as the base. What the table above says still holds. New:

| File | Ours stays | Theirs replaces ours |
|---|---|---|
| `dm/gfx/tools/dmsh_xlate/Program.cs`, three files in `dm/third_party/ryujinx` | They are as in r0.4.0-preview: the translator in the app comes from that release's APK (`make_stage.py`), and the build refuses one made from other sources. Three corrections wait for their next release: the size of a compute shader's own memory, attributes stored from the zero register, the address of a closest hit in ray tracing. | |
| `dm/gfx/nvn/dmsh_chain_vk.h`, `dmsh_chain.h` | Made again, so their versions differ from theirs. The ABI is the same, and shaders made before go on playing. **Both, in this order**: `dm/gfx/tools/dmsh_chain.py --header`, then `vk_android_build.py --header`. 0.6.0 had only the second, and every Switch game's shaders were refused at the end of preparing. The build compares them now (`nxPackToolsCheck` in `android/app/build.gradle`). | |
| `dm/gfx/vk_android/vka_psogate.h`, `vka_pso.c` | How a draw takes its pipeline out of the queue | The pipelines prepared before play, and how their cache is saved |
| `dm/gfx/vk_android/CMakeLists.txt` and the host's | `-Wl,--lto-O3` | `-O3 -moutline-atomics -flto=thin` for everything. Our flags for single files are gone. |
| `android/app/build.gradle` | A job of preparing names the app that made it, by the name the app is installed under (`Job.self`): there are two of them since P70, so upstream's `BuildConfig.APPLICATION_ID` is not used. The tests run under the first (`testApplicationId`), because a pack in another app's folder is refused. | |
| `GameActivity.java` | The menu over a game (P50), the shared controller settings | The screen at the start of a game (`StartScreen`), with the progress of the pipelines and Skip |
| `Overlay.java`, `HudLayout.java` | Everything | Their second, simple look is not here: "Minimal" is ours |
| `MainActivity.java`, `GameSettings.java`, `HomeLayout.java` | Nobody sees these pages. Only what the rest needs of them is ours. | Taken whole. `NxGameSettings`, `NxMenu`, `NxCheats`, `NxLibrary` and `NxLaunch` show what is new in them. Xenoblade Chronicles 3 has a table of its own sizes (`Profile.wtQuality`): our rows offer only what goes together, as theirs do. |
| `AndroidManifest.xml` | `SecondScreenActivity$Hold` runs in `:nx_secondary`, which has its row in the app's `Processes.table` | |
| `StorageScan.java` | Each game's folders are looked up once, not once for each pack: with 307 games "Clean up" took minutes in a test | |

"Report compatibility" of theirs is not in the app: it writes to Banana Native's own list of problems.

## Machlator 0.6.16 in `mac` (P67)

`engines/VENDOR.lock` names it under mac's `merged`. It is a three-way merge of the whole folder: base Machlator `9bcc0bd` (the import), ours (the rows above), theirs
`9f7dcd1`, 278 commits later. To see what is ours after it: `git diff --no-index <a checkout of 9f7dcd1> engines/mac`. Where both sides had changed the same place:

| File | Ours stayed | Theirs was taken |
|---|---|---|
| `runtime/graphics/metal/metal_shaders.cpp` | | Their code that drops and joins fences. Our `spirv_fences.hpp` (P45) did the same and is gone. |
| `runtime/game/game_runner.cpp` | Fences are dropped on Turnip by themselves (P45). Theirs has it off. | Everything else |
| `runtime/graphics/metal/metal_runtime_rec_draw_dispatch.inl` | The CPU is named before a dispatch only with `MACHLATOR_HOST_PROLOGUE=1` (P45). Theirs always does it. | What a command buffer still owes at the end of a compute encoder, and the stages of mesh shaders |
| `runtime/graphics/metal/metal_runtime_submit_commit.inl` | One barrier fewer at an ordinary commit (P45) | The check for a device that is gone |
| `android-app/src/main/cpp/jni_bridge.cpp`, `MachlatorJni.kt` | The phone's own sensors (P45) | The watts of the battery |
| `android-app/.../GameActivity.kt`, `OverlayPages.kt`, `OverlayTuningPages.kt` | The menu over a game is the app's own (P50) | Numbers over the game that are chosen one by one and moved with a finger. `MacMenu` and `MacRows` show the choices. |
| `android-app/.../DownloadsButton.kt`, `LauncherLogUi.kt` | | Taken away there, so here too |
| `android-app/.../LaunchGameActivity.kt` and the store's pages | Not in the app's manifest: the app has no store logins, and Android starts a game through its own entry on the home screen | They stay in the library, not used |
| `res/values*/strings.xml` | Our words where a text named Machlator or its launcher (P40), and the `mac_*` names (P15) | Everything else. The numbers over a game name the menu where they are changed. |

Seven test switches are gone with the code they switched: `MACHLATOR_TURNIP_NO_OVERLAP`, `_TURNIP_ONE_WAVE`, `_TURNIP_NO_SCALAR_ALU`, `_KEEP_PIPELINES`, `_INDIRECT_PLAIN`, `_INDIRECT_COUNT` and `_SCHEDULED_LATE`.
`MacSwitches` has all of the new ones, and `MacSettingsTest.theSwitchesAreTheOnesOfTheEngine` compares the two lists.
Shaders are translated anew at each game's first start after this merge. The files that "Save this game's shaders to a file" writes stay valid: they hold the game's own functions, and `ShaderFiles` knows the mark for multisampled passes (`MS2` to `MS8`).

## The speed review of 25 December 2026 (P70)

What was found, changed and measured, point by point, is in [`docs/AUDIT_2026-12-25.md`](../docs/AUDIT_2026-12-25.md). In the vendored files:

| File | Change | Why |
|---|---|---|
| `nx/runtime/dm/gfx/vk_android/vka_enc.c`, `vka_dev.c`, `vka_pace.h`, `vka_perf.c` | The encoder goes on spinning on a cool phone whose CPU limit is low (`vkpace_spin_hot`). Heat takes from the GPU clock floor only from 97 degrees on, and from 80 on when the player asked for a cooler phone (`vkpace_floor_heat`, `DM_VK_GPU_FLOOR_THERMAL` 1 and 2). `DM_VK_ADPF_SPAN_ANY` is 1. | A phone that lowers its clocks by an app's name was taken for a hot one. |
| `nx/runtime/dm/gfx/vk_android/vka_pso.c`, `vka_psogate.h` | `DM_VK_CS_ASYNC` and `DM_VK_PSO_DROP` are 1, and `gate_cap` follows the phone's real memory. | Missing pipelines stopped the frame. |
| `nx/runtime/dm/gfx/vk_android/vka_draw.c`, `nx/runtime/android/host/CMakeLists.txt`, `nx/.../cpp/CMakeLists.txt`, `nxlaunch.c`, `build.gradle` | `NX_QUIET` / `-PnxQuiet`: `DM_QUIET_BUILD` in every release build. | The owner's build had it (`c3db0ece`), the merge had lost it. |
| `nx/.../EldenResolution.java`, `Prefs.java`, `GameActivity.java` | What a big game starts with comes from `NxHeavy` (new, in `nx/allulator`): 720p where the game offers it, a limit of 30 for three of them, RAM saver. | Heat and memory. Everything can still be raised. |
| `nx/.../Prefs.java` | `open` goes through `SharedDefaults.open`: the file is made before it is read. | While it is not there, `MODE_MULTI_PROCESS` reads it again at every look on a thread of its own, and a late one forgot the first setting after an installation. |
| `nx/.../Pack.java`, `ShaderLibs.java`, `Job.java`, `PackService.java` | A complete shader library of an older version of the tools is enough, and "Prepare again" makes a new one. | An update of the app asked for half an hour of the same work. |
| `nx/.../Rumble.java`, `mac/.../Rumble.kt` | A controller with motors that Android does not know of counts as one that vibrates (`PadFeel.hasOwn`; `KishiMotors`, new, in `:core`). | Razer Kishi V3 Pro. |
| `mac/android-app/CMakeLists.txt` | The processor level is `MLR_ARCH`; `-PmacArch=high` builds with the level of the owner's own Machlator. | ARMv8.2 stays the level of a release, see the review. |
| `mac/.../GameActivity.kt`, `GameHud.kt` | Only heat that lasts counts (`ChipHeat`). "Preparing shaders: N left" is among the numbers while a game still makes some (`ShaderWork`, new, in `mac/allulator`). | One reading of 95 degrees held a game at 30 for minutes. Nobody saw why a first run stutters. |
| `wine/.../container/Container.java`, `Shortcut.java`, `OnboardingActivity.java`, `ui/onboarding/OnboardingComposeHost.kt`, `contentdialog/RendererOptionsDialog.java` | A new environment starts with Box64 and FEXCore on Intermediate (on Performance in 0.6.1 and 0.7.0, changed in P72), DXVK `async=1,asyncCache=1`, Mailbox. "Immediate" can be chosen. | `WineSpeed` (new, in `wine/allulator`) has the values, and moves environments that still have the old ones, once. |
| `wine/.../core/ProcessHelper.java` | The files it reads in `/proc` are closed. | One was left open for each process at each look. |
| `wine/.../contents/RemoteDriverCatalog.java` | `download(url, file)`: the package alone. | A driver is installed once, for every engine. |
| `retro/dolphin/Source/Core/DolphinLibretro/Boot.cpp` | Dolphin compiles shaders on as many threads as the phone has to spare. | It had one, and the GameCube now draws with ubershaders until a shader is there. |
| `retro/vita3k/vita3k/CMakeLists.txt` | Takes `retro/allulator/host/pace.cpp`: performance hints and the fast cores. | Retro had neither. |

## The updates of 27 December 2026 (P71)

Three-way merges on top of the ones above. `engines/VENDOR.lock` has the new versions under "merged", and what is ours after them is seen with
`git diff --no-index <a checkout of that commit> engines/<name>`. For the next one, merge again with these commits as the base.

### Winlator-Ludashi 5.1 in `wine`

Base `88d076d` (the import), theirs `99a1bc0`. Where both sides had changed the same place:

| File | Ours stayed | Theirs was taken |
|---|---|---|
| `app/build.gradle` | A library, minSdk 33, no version (P07). The tests see `core/src/testLinks`. | The Windows files and Proton come from `stevenmx2/winlator-imagefs-v2`, with checksums |
| `AndroidManifest.xml` | `${applicationId}.wine.*` (P13) | The game mode file. The app has its own of that name, which wins. |
| `XServerDisplayActivity.java` | The app's menu (P50), side bars (P16b), cool mode: with it their performance booster stays off | Everything else. The editor for touch buttons opens over the game, and the back button of the phone ends it. The window it fell back to is not part of the app. |
| `inputcontrols/ExternalController.java` | A button that was made a trigger holds it, whatever the axis says (P51) | How triggers are read |
| `widget/NativeX11View.java` | Side bars, the highest refresh rate (P45) | The rest. Style 3 of the numbers is drawn here too. |
| `contents/RemoteDriverCatalog.java` | `download(url, file)` (P70) | One HTTP client for all requests |
| `MainActivity.java` | if / else for `R.id` (P07) | New pages are made when they are opened |
| `ui/ModernSidebarHost.kt` | | Whole. Nobody sees it: `WineMenu` (`wine/allulator`) shows what is new in it. |
| `ui/settings/SettingsComposeHost.kt` | No updates of the engine's own (P13b) | The rest |
| `ContentsFragment.java`, `core/ProcessHelper.java`, `widget/VulkanXServerView.java`, `widget/XServerView.java`, `xenvironment/components/SysVSharedMemoryComponent.java` | | Theirs. They do what ours did. In `ProcessHelper` that is the closing of files; the two things of P46 stay ours. |

And after the merge:

| File | Change | Why |
|---|---|---|
| `container/Container.java` | `getUseDisplayX` is off where nothing was chosen, theirs is on. | Vulkan stays what games start with. DisplayX can be chosen. |
| `core/GameSaveManager.java` | The list of where saves came from (`save.json`) is read and written beside the copies (`getGameDir`). | The copies are in the game's folder now, and the list stayed behind. |

`WineMenu`, `WineGameSettings`, `WineSettings` and `WineComponents` have rows for what is new: ZeroFG and WFG beside Lossless Scaling, 19 effects, the filters, effects and colours of DisplayX,
18 numbers over the game, the performance booster, the pointer's colour, even spacing of frames, and Gladio as an OpenGL driver. A game that had added frames on keeps Lossless Scaling, though theirs starts with ZeroFG now.

### Machlator 0.6.43 in `mac`

Base `9f7dcd1`, theirs `9510956`, 38 commits later. The rules of P67 hold. Theirs has a Chinese launcher now: its texts have the `mac_*` names too (P15), and do not name Machlator (P40). Four more texts
got such a name because Winlator 5.1 has the same: `hud_battery_temp`, `hud_cpu_temp`, `hud_layout`, `hud_power`. In `GameActivity.kt` a game keeps its refresh rate when it asks for one, and otherwise only
gets the fast screen when `asksFastScreen` says so (P45). `MacRows` shows Arm NFRU, "Repair the added frames", the gyroscope's speed up and down, and the settings of a game that was packed on the phone.

### Banana Native of 27 December 2026 in `nx/runtime`

Base `ae54055`, theirs `77f8aae` of the branch `android`. The rules of P59 and P69 hold.

| File | Ours stayed | Theirs was taken |
|---|---|---|
| `dm/gfx/vk_android/vka_draw.c` | Elden Ring's passes | Quad strips as triangle lists |
| `dm/gfx/vk_android/vka_pso.c` | A draw takes its pipeline out of the queue | Pipelines are prepared while the game loads, on four threads at most |
| `dm/gfx/tools/vk_android_same.tsv` | One row more: the tools for shaders of P69 and of this version make the same. All 21,260 files of a game were made with both and compared. Only the version in them differs, so shaders that were made before stay. | |

`NxGameSettings` has a row for what the game sees a controller as (`DM_PAD_STYLE`).

### The console cores

ARMSX2 3.1, Dolphin 2612, and PPSSPP, mGBA and Vita3K as of these days. The rows of P62 and P63 were carried over. Dolphin does not open saved states of the version before.
Vita3K takes another rate of the screen only from a game's own settings now, so `VitaActivity` writes them for a game that has one.

Held back: SwanStation (its core was written anew in C between the 25th and the 27th, 107 commits without a release), and Azahar 2128 (an alpha so far).

### A folder for each game

| File | Change | Why |
|---|---|---|
| `mac/.../GameLibrary.kt` | `moved`: a game is known under its new place, with everything it had. | The game goes into its folder. |
| `mac/.../LogStorage.kt` | The logs of a game with a folder are in there. | Same |
| `nx/.../AppStorage.java` | `pack()`: the prepared data of a game with a folder is in there. | Same |

`GameFolders` in `:core` says what goes where; `NxHome`, `WineHome`, `MacHome` and `Home` (`retro/allulator`) do it for each engine.

## What GameHub 7 has, in `wine` (P72)

| File | Change | Why |
|---|---|---|
| `core/DefaultVersion.java`, `res/values/arrays.xml`, `assets/dxwrapper/dxvk-2.3.1-gplasync.tzst`, `dxvk-1.10.3-async.tzst` | Games start with DXVK that does not wait for its shaders. The versions without it are still there. | Less stutter. The files are the builds of the two projects themselves (`allulator/licenses/DXVK.txt`), compared by SHA-256 on 28 December 2026. |
| `assets/fexcore/fexcore-Cross86-0.1.0.tzst` | Cross86 (`allulator/licenses/CROSS86.txt`), out of `Cross86-0.1.0-7e979943.wcp`, SHA-256 `68c46a0b5af37d6d954586314870096f01ad9c3660b03bb4222acf2496ad2cf6`. | A second translator in FEXCore's place |
| `xenvironment/components/GuestProgramLauncherComponent.java` | `CROSS86_PRESET` says what "Speed or stability" says. | Cross86 reads none of FEXCore's settings. |
| `contentdialog/RepositoryManagerDialog.java`, `contents/RemoteDriverCatalog.java`, `contents/ComponentCatalogCache.java` | The Rutabaga drivers are among the downloads. One release that gets every new file can be a list too. | GameHub's Turnip with repairs for single games. Not packed with the app. |

`WineRuns` keeps the speed and the settings of the last twelve times a game was played, `WineCross86` is the name for that version of FEXCore, and `WineSpeed.asyncOnce` moves the games that nobody had chosen a DXVK for.

## The buttons on the screen of a Windows game (P73)

| File | Change | Why |
|---|---|---|
| `XServerDisplayActivity.java` | When the touch buttons are there is decided in one place, `applyTouchButtons`, by `TouchButtons` (new, in `wine/allulator`): Auto, Always or Never, and the layout. The old list of layouts and its dialog are gone. | A game with "None" got the layout that was used last in any game, its menu still said "None", and a connected controller changed nothing. |
| `winhandler/WinHandler.java` | Says when a controller comes or goes. | Auto |
| `widget/InputControlsView.java` | `letGo`: what a finger holds is let go of before the buttons go away. | A key stayed pressed. |
| `container/ShortcutPresetManager.java` | `touchButtons` is among the settings of the controls. | A preset keeps it. |

A layout that gives a controller's own buttons another meaning still does so with Auto, out of sight. Whether the buttons are drawn is kept under a new name, `touch_buttons_drawn`: with 0.8.0 people turned the old one off to get rid of them.

## The overlay of a Windows game (P74)

| File | Change | Why |
|---|---|---|
| `XServerDisplayActivity.java` | The old list of the overlay's looks does nothing when it names the look that is already there. | An Android list says its choice by itself when it is first drawn. That was saved as the game's own choice, so a game that was played once with the overlay on kept it when Allulator's setting was turned off. |

`WineSpeed.overlayOnce` (ours) takes that choice out of the games once, after the update.
