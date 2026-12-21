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
| P12 | `nx/runtime/dm/third_party/libadrenotools/src/driver.cpp`, `src/hook/hook_impl.cpp` | `dlopen` the new names. | adrenotools loads the hook libraries by file name. The PS4 build's `Ps4Hooks.java`, `prepare_ps4.py`, `test_dual_apk.py` and `DualProbe.java` still use the old names: P08 renames them if it is done. |
