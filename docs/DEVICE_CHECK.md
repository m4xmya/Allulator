# Phone check

The first run of the real app on a phone. Everything here was only tested on a computer until now.

## Install

- The APK is `app-release.apk`, about 680 MB, package `com.allulator.app`.
- **It does not install over an older test build** as long as builds are signed with a debug key ([`SIGNING.md`](SIGNING.md)): uninstall
  the old one first. That deletes its data, so copy saves you want to keep.
- Android may warn that the app was made for an older Android (targetSdk 28, which the Windows engine needs): continue.

## What to try

| # | Do | Passes when |
|---|---|---|
| 1 | Look at the app's name and icon after installing. | "Allulator", in English and in Arabic. |
| 2 | Open it. | The agreement comes first. The button works only after the box is ticked. |
| 3 | Agree, allow "All files access", come back. | One progress bar (a few minutes, once), then an empty Home. Android asks about notifications: allow them, a running game needs one. |
| 4 | **+**, then a Windows game's `.exe` or its folder. | Allulator names it by itself and it is on Home. |
| 5 | **+**, then a Switch 2 game's file or folder. | Same. It is prepared once, with a percentage, then it is ready. |
| 6 | **+**, then a Mac game's `.app` folder or `.dmg`. | Same. |
| 7 | Play each one. | It reaches gameplay as in the original app. |
| 8 | In a game press the phone's Home button, then Allulator's icon. | Back in the same game. |
| 9 | Leave each game. | Home, with the game first in the list. |
| 10 | Hold a cover › Game settings: change the side bars and the resolution, play again. | The game uses them. |
| 11 | Settings › Performance › Graphics drivers: install a driver `.zip`, choose it. | It is listed once, and games start with it. |
| 12 | Settings › Look › Game art: paste your SteamGridDB key. | Covers appear by themselves. |
| 13 | Remove a game without its files, and add it again. | Its files are still there. |
| 14 | Use only a controller for 4, 7 and 10. | Everything can be reached. |

## If something fails

Send the number, what you saw, and right after it:
1. `adb logcat -d > logcat.txt`
2. The logs, if there are any:
   - Switch 2 game: `Android/data/com.allulator.app/files/nx/logs/`
   - Mac game: the `logs` folder beside the game's `.app`, or `Android/data/com.allulator.app/files/mac/logs/`
