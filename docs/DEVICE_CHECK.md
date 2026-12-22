# Phone check

The first run of the real app on a phone. Everything here was only tested on a computer until now.

## Install

- The APK is `app-release.apk`, about 680 MB, package `com.allulator.app`.
- **It does not install over a test build from before 23 December 2026** ([`SIGNING.md`](SIGNING.md)): uninstall the old one first. That
  deletes its data, so copy saves you want to keep. From then on every build installs over the one before.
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
| 12 | Settings › Look and sound › Game art: paste your SteamGridDB key. | Covers appear by themselves. |
| 13 | Remove a game without its files, and add it again. | Its files are still there. |
| 14 | Use only a controller for 4, 7 and 10. | Everything can be reached. Typing text still needs the phone's keyboard. |
| 15 | Look at the edge beside the camera, in the app and in a game of each kind. | The picture goes to the edge, no black strip. No button lies under the camera. |
| 16 | In a game of each kind swipe from the left, and press the controller's middle button. | The same menu, with the same look, in all three. |
| 17 | Settings › Controls › Try your controller: press every button, with a Kishi V3 Pro also the two on the back and the two extra on top. | Each one shows. What was changed under Buttons counts in every game. |
| 18 | A game's settings › Saves: Search for game saves, back up, delete a save in the game, restore. | The save is back. |
| 19 | A game's settings: ready-made shaders from a file. | It is taken if it fits the game, refused with a reason if not. |
| 20 | A Windows game with "Keep the phone cooler" off, then on (Settings › Performance), 10 minutes each. | Cooler with it on, and the frame rate stays even. |
| 21 | Start an Android game from Home. | It has the phone to itself. Allulator is there again when it is left. |
| 22 | Leave a long `.dmg` installation and open another app. | It goes on, with a notification. |

## Icon, colours and sounds

| # | Do | Passes when |
|---|---|---|
| 23 | Settings › Look and sound › Icon and colour: choose each one, then leave the app. | The app changes at once. On the home screen there is one Allulator icon, in that colour. Themed icons work. |
| 24 | Change the colour, then start a game right away. | The game keeps running. The icon changes later. |
| 25 | Put a game on the home screen, change the colour twice, start the game from there. | It starts. |
| 26 | Open the menu over a game. | It has the chosen colour. |
| 27 | Carousel: hold a direction. | No crackle, no pile-up, quiet enough to hear a hundred times. |
| 28 | Put the phone on silent. Then play music and use the app. | No sound on silent. The music goes on. |

## If something fails

Send the number, what you saw, and right after it:
1. `adb logcat -d > logcat.txt`
2. The logs, if there are any:
   - Switch 2 game: `Android/data/com.allulator.app/files/nx/logs/`
   - Mac game: the `logs` folder beside the game's `.app`, or `Android/data/com.allulator.app/files/mac/logs/`
