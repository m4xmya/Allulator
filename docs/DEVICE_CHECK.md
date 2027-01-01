# Phone check

The first run of the real app on a phone. Everything here was only tested on a computer until now.

## Install

- The APK is `Allulator-<version>.apk` (`app-standard-release.apk` from a run on GitHub), about 680 MB, package `com.allulator.app`.
- The second one, `Allulator-ludashi-<version>.apk`, is the same app as `com.ludashi.benchmark`. It goes beside the first and has its own data.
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
| 28 | Put the phone on vibrate, then on silent. Then play music and use the app. | Sounds on vibrate, none on silent. The music goes on. |
| 29 | Close the app and start it. Start it again and tap at once. | The logo rises with its sound, once, then Home. A tap ends it. There are not two logos after each other. |
| 30 | Leave a game. | Home comes back without the opening. |
| 31 | Home, with a controller only: Down from the games, in the row and in the grid. | The gear, then the plus, with a ring. Up goes back to the same game. |
| 32 | Start a game of each kind from its cover. | The cover grows with "Starting", and the game follows without a flash. |
| 33 | Look at a game without a picture. | Its icon, name and platform on the platform's own pattern. |

## Beside the picture, and heat

| # | Do | Passes when |
|---|---|---|
| 34 | A game of each kind that is not as wide as the screen: Side bars, each choice. | The platform's pattern and colour. No icon or number lies under the camera. Each button on the panel does what it says. |
| 35 | A Windows game with a limit of 30, ten minutes, "Fastest cores only when needed" on and off (Settings, Advanced, Processor). | The frame rate stays even. Cooler with it on, or no difference: in Stray at 30 there was none. |
| 36 | Elden Ring, "Keep the phone cooler" off, then on (the game's settings, Resolution), ten minutes each in the same place. | Cooler with it on, and an even 30. Text and menus can still be read at 720p. |

## Banana Native 0.4.0 (P59)

Copy the saves out first.

| # | Do | Passes when |
|---|---|---|
| 37 | Start a Switch 2 game that was prepared by 0.2.x, without preparing it again. | It reaches gameplay, with no black screen and no missing objects. |
| 38 | Elden Ring: a save in the open world, a fog gate, a grace, then ten minutes. | The picture is as it was in 0.2.1: ground, water, fog and characters. As it comes it has a limit of 30 (check 99). With the limit off and "Aim for 60 fps" on it goes above 30 where the phone can. Note the frame rate and the heat of both. |
| 39 | Elden Ring after an update of the app: start it. Then its page, Prepare, "Prepare again". | It starts without preparing. "Prepare again" asks first, ends, and the game still starts with its saves. |
| 40 | Ocarina of Time in Kakariko: walls and trees, and load the save three times. | Nothing flickers. The memory does not fill up. |
| 41 | A Switch 2 game: the phone's Home button, two other apps, then back. | The same game, where it was. |
| 42 | Prepare two games one after the other, and play a third while they are prepared. | Preparing waits during play and goes on by itself. |
| 43 | A game's settings, Your own cheat files: add a .txt for this version, start the game, switch it on in the menu. | It is under "Cheats from" its file, and it works. A file for another version is refused with its number. |
| 44 | Volume in the menu of a running game, then "Same volume as the other games". | It is heard at once. Another game keeps its own. |
| 45 | "Set it for this game alone" under added frames, and the numbers over one game. | The other games stay as they were. |
| 46 | Settings, Storage, Games folders: add a folder, put a new game into it, close Allulator and open it. | The new game is in the library and is not prepared by itself. A game that was removed does not come back. |
| 47 | Settings, Saves: copy the saves out, choose a folder, play and save, then go back to Allulator's own place. | The newest save is there each time. What was replaced is under the game's backups. |
| 48 | A game with gifts or events: add a file of them, then look for them in the game. | The game has them. |
| 49 | A game that reads amiibo: the menu, "Scan an amiibo". | The row is there only while the game asks, and the figure counts. |
| 50 | A phone with two screens: "Keep the other screen for the game" on. | The other screen is black, and the game stays open. |

## Touch buttons (P60)

| # | Do | Passes when |
|---|---|---|
| 51 | Without a controller: Elden Ring, then another Switch 2 game. | Elden Ring has its own pictures. The other game has a plain controller with two sticks, and a tap on the picture reaches a game that uses the touchscreen. |
| 52 | In the other game's menu, Controls, Kind of buttons: "Like a phone game", then "What fits the game". | At once: plain buttons and a swipe that turns the camera, then the controller again. Elden Ring's buttons stay where they were moved to. |
| 53 | Elden Ring: load a save in the open world three times, each after a new start of the game. | It loads each time. |
| 54 | Elden Ring, then another Switch 2 game: menu, Controls, "Move and resize the buttons". Drag one button, tap it, Bigger, Hide, Hide again, Done. | Only that button changes. It is there and works where it is drawn, also after a new start. |
| 55 | The other game, the same page: "Groups", then drag A B X Y. | The four move together. A button that was moved by itself stays. |
| 56 | Elden Ring with "Keep the phone cooler" on, ten minutes in the open world from a cool phone. | It holds 30 without small jumps. The log has no "die thermal release" below 88 degrees. |

## PlayStation, PlayStation 2, PSP and PS Vita (P62)

| # | Do | Passes when |
|---|---|---|
| 57 | Add a game of each console: the .cue or .chd of a PlayStation game, a PlayStation 2 .iso, a PSP .iso. | Each is under its own console's name, with the game's title. |
| 58 | Start the PlayStation 2 game before any BIOS was added. | It asks for the BIOS. With a wrong file it says so; with your own it starts. |
| 59 | Each game for five minutes, with a controller, then without one. | Picture, sound without gaps, every button, and the touch buttons go when a controller comes. |
| 60 | The menu over each game: Save this moment, play on, Load. Then leave and start the game again. | The moment comes back. The next start offers "Go on from where you left". |
| 61 | Save in the game itself, leave, start it from the beginning. | The save is there. "Save a copy" in its settings makes a file, "Import save" in the game's sheet takes it. |
| 62 | Sharpness 1x and the highest, the three filters, the whole screen, "Fast". | Each changes at once, or the row says that it counts at the next start. |
| 63 | A driver from Settings, GPU drivers, for one game of each console. | It starts, and the panel names the driver. |
| 64 | Switch to another app and back, lock the phone and unlock it, during each game. | The game waits and goes on. |
| 65 | Add a PS Vita homebrew .vpk and start it. | It is installed under its own name and picture, runs, and the file can be deleted afterwards. |
| 66 | Add a game from the shop that is not encrypted, before the system files. Then an encrypted one. | The first asks for the two .PUP files and starts with them. The second says that encrypted games can't be used. |
| 67 | A PS Vita game: touch the picture, then "Back" and touch it again, tilt the phone, type a name where the game asks for one. | The game feels each of them. What is typed is seen above the keyboard. |
| 68 | A PS Vita game: the menu, volume, Resolution, Trophies, Restart, Leave. | The game waits meanwhile, and each does what it says. |
| 69 | A driver from Settings, GPU drivers, for a PS Vita game. | It starts, and the panel names the driver. |

## Nintendo 64, GameCube, DS, 3DS and Game Boy (P63)

| # | Do | Passes when |
|---|---|---|
| 70 | Add a game of each: .z64, .iso or .rvz, .nds, .3ds or .cci that is not encrypted, .gb, .gbc, .gba, and one of them inside a .zip. | Each is under its own console's name, with the game's title, DS and 3DS games with their picture. |
| 71 | Each game for five minutes, with a controller, then without one. | Picture, sound without gaps, full speed, every button and both sticks. |
| 72 | Checks 60, 61 and 64 for each of them. | The same as there. |
| 73 | A DS and a 3DS game: touch what the lower screen shows, then the SCR button until the first way is back. | The game feels the touch where the finger is, in every way to show the screens. |
| 74 | A DS game that listens: the MIC button, then blow at the phone. | Android asks for the microphone at that moment, not before. Both work. |
| 75 | A game that is tilted, and a 3DS game with motion: tilt the phone. | It moves the same way as the phone. |
| 76 | A Nintendo 64 game: Picture, Drawn, "Exact", start again, then with a GPU driver from Settings. | It draws, or says that this phone can't. It does not close by itself. |
| 77 | A GameCube game at 1×, 2× and 3×, ten minutes each. | Full speed at 1× at least. Say from which one it slows down. |
| 78 | An encrypted 3DS game, a Wii game, a game only for the DSi. | Each is refused with the reason, before it starts. |

## Home, covers and Mac games (P65 to P67)

| # | Do | Passes when |
|---|---|---|
| 79 | Settings › Look and sound: Home as a grid, then as one row, each with "Group by platform" on and off. | The four ways to see the games change at once. |
| 80 | One row by platform: swipe up and down, then the same with a controller, quickly. | The next platform slides in from that side. Coming back, the row is where it was. |
| 81 | Hold a cover › Find a cover: write another name, search, pick a cover. | The cover changes, and is still there after the app is closed and opened. |
| 82 | A Mac game that ran before this version: start it, play for ten minutes, start it again. | The first start takes longer, the second does not. The picture and the speed are as before or better. |
| 83 | In a Mac game: Performance overlay, choose three of them, move them with a finger. | Only those three are shown, there, also in the next Mac game. |
| 84 | A Mac game with a camera and a controller that has a gyroscope: Aim by moving the phone or controller. | Turning the controller moves the camera, the right way round. |

## Controller engaged and Switch 2 games (P68 and P69)

| # | Do | Passes when |
|---|---|---|
| 85 | On Home, connect a controller by Bluetooth, then one by cable. | The animation shows once for each, with the controller's name, sound and vibration together. |
| 86 | The same, and press a button or touch the screen in the middle of it. | It ends at once with its sound, and the button does nothing else on Home. |
| 87 | Afterwards move with the controller. | What was in focus before is in focus again. |
| 88 | Connect a controller while a game runs, and one while the phone is silent. | The game is not covered. No sound from a silent phone. |
| 89 | Elden Ring: load the save, ten minutes at the limit of 30. | As in the version before, with the new screen at the start. |
| 90 | A Switch 2 game that ran before: start it, Skip at the start screen once, then without. | Its shaders are still ready. Skip starts it at once. |
| 91 | A game that says it is not tested yet. | The app asks once, not at the next start. |
| 92 | In a Switch game's settings: Console mode, Touching the picture as mouse, Cheats, Mods. | Each does what it says in the game. |
| 93 | A Switch 2 Edition: change its resolution, start it. | The edition uses it. |
| 94 | Xenoblade Chronicles 3: each Resolution in its settings, then start it. | The 3D resolution offers only what goes with it, and the game starts at that size. |

## The speed review (P70)

Leave the phone alone for ten minutes before each measurement, and compare two settings in turns (one, the other, one, the other), not one after a long session of the other.

| # | Do | Passes when |
|---|---|---|
| 95 | Install both APKs of a release. Open each, and add the same game to each. | Both are installed and open. Each has its own games and saves. |
| 96 | The same Switch 2 game for ten minutes in each of the two, from a cool phone. `adb shell cat /sys/devices/system/cpu/cpu*/cpufreq/scaling_max_freq` every minute. | Write down the limits, the frame rate and the heat of both. The second app is worth it only if its limits stay higher while the phone is cool. |
| 97 | `adb shell dumpsys game` and `adb shell dumpsys performance_hint` while a game of each kind runs. | The app is listed as a game, and there is a hint session with threads in it. The app is made for Android 9 (targetSdk 28), and nobody has checked yet that both work with that. |
| 98 | Prepare a Switch game with this version, to the end. | It ends without an error and starts. In 0.6.0 no game's shaders could be made. |
| 99 | Elden Ring as it comes, ten minutes in the open world. | It starts at 720p with a limit of 30, holds it, and the numbers show no clock limit. 1080p and 60 can still be chosen. |
| 100 | A Switch 2 game the first time it is played, with "Prepare drawing in the background" on, as it comes. | No long stops. A thing that is missing for a moment is there afterwards. A sky or a light that stays away is a fault: write down the game. |
| 101 | A GameCube game the first time it is played. | No stops when something new appears. |
| 102 | Settings, Older consoles, Resolution of the older consoles: High, then Native, for a PlayStation 2 and a GameCube game. | The picture changes, and Native is cooler. A game with a resolution of its own keeps it. |
| 103 | A Windows game that ran in 0.6.0, as it comes, then with "Speed or stability" on Compatibility. | It still starts. Write down the frame rate of both. |
| 104 | A Windows game that does not start as it comes. | The message at its end offers Compatibility, and it starts then. |
| 105 | A Mac game for ten minutes, the first time after the installation. | "Preparing shaders: N left" is among the numbers and counts down. The game is not held at 30 by a short peak of heat. |
| 106 | A Razer Kishi V3 Pro with Razer Nexus closed: Settings, Controllers, Try your controller. | Android asks for the USB device once. Both handles vibrate, also in a game. |
| 107 | Turn the phone's performance mode off for Allulator, start a game, answer, start another. Then turn it on in the phone's game panel and look at Settings, Performance. | "Performance mode is off" comes before the first game only. The row in Performance is there while it is off and gone when it is on (`adb shell cmd game list-modes com.allulator.app`). |

## A folder for each game, and the updates of 27 December 2026 (P71)

Keep a copy of the saves of each game before these.

| # | Do | Passes when |
|---|---|---|
| 108 | Add a game of each kind: Windows, Switch, Mac, one of the older consoles. | `Games/<its name>/game` on the phone has its files, and the place they came from does not. It starts. |
| 109 | Save in each game, leave it, and look into `Games/<its name>/saves` with a file manager. | The save is there, with today's date. |
| 110 | A game that was in the library before: "Move to its own folder" in its sheet, then start it. | Its files, saves and shaders are in the folder. It goes on where it was, and no shaders are made again. |
| 111 | In a game's sheet: "Import save" with a file, then "Import save folder" with a folder. | The game loads what was brought in. The save that was there before is in `older`, and so is the file that was picked. |
| 112 | A Switch game: Prepare, look for a folder, and choose prepared files. | They are in `Games/<its name>/shaders` afterwards, and the game starts without preparing. |
| 113 | Remove a game from the library and leave its files, then add it again out of its folder. | Its saves are there at once. |
| 114 | A Windows game that ran in 0.6.1, the first start after the update. | Windows is set up again once (its files are newer), then the game starts with its saves. |
| 115 | Windows, Added frames: ZeroFG, WFG and Lossless Scaling in turns, in the menu over a game. | Each can be turned on and off while the game runs. A game that had Lossless Scaling before still has it. |
| 116 | Windows, output DisplayX: Effects and Colours in the menu, then Vulkan again. | Each row changes the picture, and "Reset the colours" puts it back. |
| 117 | Windows, an old OpenGL game with the driver Gladio. | It starts, or says why not. |
| 118 | Windows: change the places of the touch buttons over a running game, and end it with the phone's back button. | The game goes on, and the buttons are where they were put. |
| 119 | A Mac game that ran in 0.6.1, ten minutes. | As before. Its shaders may be made once more. |
| 120 | A Switch 2 game that ran in 0.6.1. | It starts without preparing again. |
| 121 | A Switch game with motion controls, docked, "The game sees your controller as": A pair of Joy-Con. | The game shows a pair, and takes the controller's motion. |
| 122 | One game of PlayStation 2, PSP, PS Vita, GameCube and Game Boy, each with a save from 0.6.1. | The game's own save loads. A saved moment of a GameCube game says that it may be from an older version, and nothing breaks. |

## What GameHub 7 has (P72)

| # | Do | Passes when |
|---|---|---|
| 123 | A game with side bars: look at the camera, then turn the phone around. | The ring goes around the camera, on both sides. |
| 124 | A Windows game that nobody changed DXVK for, two starts. Look at its settings, DirectX. | It says 2.3.1-gplasync. The second start stutters less than the first. A thing can appear a moment late, but none stays away. |
| 125 | A 64-bit and a 32-bit Windows game: Processor, Runs with, Cross86. Then back to FEXCore. | Both start with each. The first minutes with Cross86 are slower. |
| 126 | Settings, Performance, Download a driver. | Rutabaga is a group of its own, with the newest first. One installs, and a game starts with it. |
| 127 | Play a Windows game for five minutes, change its resolution, play again. Then "Speed on this phone" in its settings. | Both times are there with their frame rates. "Use" on the first brings its resolution back, and the controls stay. |
| 128 | Pick a folder with several games in "Add a game", tick some of them. | Only these are added, each in its folder. |
| 129 | "Add a game", "Find games on this phone", with games in several folders and on a card. | Within two minutes it lists the games that are not in the library. Nothing is ticked. What is ticked is added. |
| 130 | Another Crab's Treasure with "Speed or stability" on Intermediate ("In between"). Then its frame rate with Intermediate and with Compatibility, in the same place. | It gets past its intro. Write down both frame rates. |
| 131 | A Windows game that is stuck, for example Another Crab's Treasure on Fast. Then a game that loads for long, and a paused game, each for more than a minute. | The message comes after about a minute, and "Use Compatibility" is kept for the next start. It never comes while a game loads or is paused. |
| 132 | A Windows game: long press, "Speed or stability". Then look in its settings, Performance. | Both show and change the same value. |
| 133 | The test apps named `com.antutu.ABenchMark` and `com.primatelabs.geekbench6` beside `com.allulator.app`: the same game in the same place, one after the other, each from a cool phone. | Write down the clock limits of the middle and fast cores and the frame rate of each. |
| 134 | A Windows game with "Buttons on the screen" on Auto: start it with a controller connected, disconnect it, connect it again. | No buttons at the start. They come within a second and go again. The controller is player 1 each time. |
| 135 | The same game on Never, after another game was played with a layout. Then on Always with a controller. | Never: no buttons, also after a restart. Always: buttons and controller. |
| 136 | Settings, Picture, Performance overlay off. Then a Windows game that showed the overlay before. | No overlay. On again: it is back at the next start. |
| 137 | The same game with its own Performance overlay on Off, and Allulator's on. | No overlay in this game, also after a restart. |
| 138 | FPS limit under Performance, in a Windows game's settings and in the menu over it. | Both show the same value, and a change in the menu works at once. |
| 139 | Persona 4 Arena Ultimax, the opening movie: with "Speed or stability" on Intermediate, then on Performance. | Write down whether the movie runs smoothly with each. |
| 140 | On Home, connect a controller, with the phone sideways and upright, in each sound set. | One hit that is seen, heard and felt together. The controller's name with "Connected", then Home. Nothing stutters. |
| 141 | A Switch 2 game (and a Windows/Mac/console game): long press, "Find save in folder", and pick a parent folder holding saves of several games in subfolders. | Only this game's save is imported into its save folder (or a list opens when several copies exist). The searched folder is not modified, and an unrelated folder imports nothing. |

For 133: the OnePlus 15's own list (`sys_thermal_control_config.xml`, version 2026081510, as published by TheMuppets) has two rules for benchmarks. AnTuTu and Ludashi share one. 3DMark and Geekbench share the other, which holds back the processor one heat step later but dims the screen from step 9. On a realme GT 7, 3DMark is held back from the start and Geekbench is not.

## If something fails

Send the number, what you saw, and right after it:
1. `adb logcat -d > logcat.txt`
2. The logs, if there are any:
   - Switch 2 game: `Android/data/com.allulator.app/files/nx/logs/`
   - PlayStation, PlayStation 2, PSP or PS Vita game: the message after the game ended, "Share the log"
   - Mac game: the `logs` folder beside the game's `.app`, or `Android/data/com.allulator.app/files/mac/logs/`
