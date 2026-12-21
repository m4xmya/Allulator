# Device check 1 (P16)

The build opens a temporary list with three rows. Each row opens one engine's **own** screens, the way its standalone
app looks. Allulator's own Home comes after this check passes (Phase D).

## Install

- APK: `app-release.apk` (680 MB). It is a release build signed with the debug key, so it installs beside the original
  apps: package `com.allulator.app`.
- `adb install -r app-release.apk`, or copy it to the phone and open it. Android may warn that the app was made for an
  older Android (targetSdk 28, which Winlator needs): continue.
- On first start, give **All files access** when Winlator or the Switch 2 engine asks.

## What to try, one engine at a time

| Row | Do | Passes when |
|---|---|---|
| Windows | Open it. Wait for the first-start install (several minutes). Make a container, then start a game or an .exe you use with Winlator Ludashi. | The install finishes and the game runs as in Winlator Ludashi. |
| Switch 2 | Open it. Add Elden Ring or DK Bananza from your own files, **Prepare**, then **Play**. | Prepare finishes and the game reaches gameplay as in Elden Native. |
| macOS | Open it. Add a game, then start it. | The game boots as in Machlator. |

Also check:
- The light/dark choice in the Switch 2 engine's settings changes only its own screens.
- Winlator shows no Stores entry. Stores are out of v1. Machlator's **Store** tab is still there: please skip it, it gets
  hidden in a later patch.
- There is no Updates section in any engine's settings.

## If something fails

Right after it fails, send:
1. The row and the step.
2. `adb logcat -d > logcat.txt`
3. Engine logs, if there are any:
   - Switch 2: `Android/data/com.allulator.app/files/nx/logs/`
   - macOS: the `logs` folder beside the game's `.app`, or else `Android/data/com.allulator.app/files/mac/logs/`
