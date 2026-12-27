<div align="center">

<img src="docs/pictures/icon.png" width="132" alt="Allulator's icon: an A that is a handheld console">

# Allulator

**Your Windows, Switch 2, Mac, PlayStation, PlayStation 2, PSP, PS Vita, Nintendo 64, GameCube, DS, 3DS and Game Boy games, on your Android phone. One app, one library.**

[![Website](https://img.shields.io/badge/Website-m4xmya.github.io-8E6BE8?style=for-the-badge&labelColor=1A1A1E)](https://m4xmya.github.io/)
[![Downloads](https://img.shields.io/github/downloads/m4xmya/Allulator/total?style=for-the-badge&label=Downloads&color=FF6A22&labelColor=1A1A1E)](https://github.com/m4xmya/Allulator/releases)
[![Build](https://img.shields.io/github/actions/workflow/status/m4xmya/Allulator/build.yml?branch=main&style=for-the-badge&label=Build&labelColor=1A1A1E)](https://github.com/m4xmya/Allulator/actions/workflows/build.yml)
[![Android 13+](https://img.shields.io/badge/Android-13%2B-A8D020?style=for-the-badge&labelColor=1A1A1E)](#what-you-need)
[![License: GPL-3.0](https://img.shields.io/badge/License-GPL--3.0-2F8FE0?style=for-the-badge&labelColor=1A1A1E)](LICENSE)
[![Stars](https://img.shields.io/github/stars/m4xmya/Allulator?style=for-the-badge&label=Stars&color=F0306E&labelColor=1A1A1E)](https://github.com/m4xmya/Allulator/stargazers)

[Website](https://m4xmya.github.io/) · [Download](#download) · [Pictures](#on-a-phone) · [What it does](#what-it-does) · [Disclaimer](#disclaimer) · [What you need](#what-you-need) · [What it is made of](#what-it-is-made-of) · [Build it](#build-it) · [Terms of use](docs/TERMS.md)

<img src="docs/pictures/home.jpg" width="860" alt="Home on a phone: a Switch 2, a Windows, a Mac and an Android game in one row">

</div>

> [!WARNING]
> **Allulator is an experimental tool for emulation and compatibility research.** Some games run, some run badly, many do not run at all.
> It is young, and so far it has been tried on one phone: a OnePlus 15 (Snapdragon 8 Elite Gen 5, 16 GB). What is done and what is not is in
> [the plan](docs/ALLULATOR_PLAN.md).

> [!IMPORTANT]
> **Only for games you own.** Allulator comes with no games, keys, firmware or system files, does not help to find any, and its
> [terms](docs/TERMS.md) do not allow piracy. Please read the [disclaimer](#disclaimer).

## Download

**[Get the newest APK](https://github.com/m4xmya/Allulator/releases/latest)** from Releases, open it on the phone and allow the installation. The file is about
700 MB. After that the app tells you when there is a new version. It asks for no account and no sign-in.

From 0.6.1 on a release has two files. Take `Allulator-<version>.apk`. The other one, `Allulator-ludashi-<version>.apk`, is the same app under the name
`com.ludashi.benchmark`: phones of OnePlus, OPPO, realme and Xiaomi can hold apps they do not know to lower clock rates, so try it there when games are slow
while the phone is cool. It is installed beside the first one and has its own games, saves and settings. It cannot be on a phone together with the Ludashi benchmark.

More on the website: [requirements and compatibility](https://m4xmya.github.io/requirements/) and the [FAQ](https://m4xmya.github.io/faq/).

## On a phone

A OnePlus 15, three kinds of game, one app. The bar on the left is Allulator's own: the frame rate, the heat and the menu.

<div align="center">

<img src="docs/pictures/stray.jpg" width="860" alt="Stray, a Windows game, at 30 frames per second">

**Windows** · Stray, 720p, limited to 30 fps and steady there · [video](https://github.com/m4xmya/Allulator/releases/download/v0.2.0/windows-stray.mp4)

<img src="docs/pictures/control.jpg" width="860" alt="Control, a Mac game, at 30 frames per second">

**Mac** · Control Ultimate Edition, 1080p, limited to 30 fps, 27 to 31 in play · [video](https://github.com/m4xmya/Allulator/releases/download/v0.2.0/mac-control.mp4)

<img src="docs/pictures/elden-ring.jpg" width="860" alt="Elden Ring, a Switch 2 game, at 30 frames per second">

**Switch 2** · Elden Ring Tarnished Edition, 1080p, limited to 30 fps, 28 to 31 in its first cave. It makes the phone hot

<img src="docs/pictures/menu.jpg" width="860" alt="The menu over a game">

**The menu**, the same over every game

<table><tr>
<td><img src="docs/pictures/game-page.jpg" alt="A game's own page"></td>
<td><img src="docs/pictures/performance.png" alt="A game's performance settings"></td>
<td><img src="docs/pictures/saves.png" alt="A game's saves"></td>
</tr></table>

<table><tr>
<td><img src="docs/pictures/controls.png" alt="One page for controllers"></td>
<td><img src="docs/pictures/look.png" alt="Choosing the icon and the colour of the app"></td>
</tr></table>

</div>

## What it does

- 🎮 **One library.** Windows, Switch 2, Mac, PlayStation, PlayStation 2, PSP, PS Vita, Nintendo 64, GameCube, Nintendo DS, Nintendo 3DS, Game Boy (Color and Advance too) and Android games side by side, as a grid or a carousel. Pick a game's file or folder and Allulator finds out what it is.
- 🕹️ **Made for a controller.** Every screen works without touching the phone. One page sets up an Xbox or PlayStation controller, a Razer Kishi or any other, for all games at once, with a live test of every button.
- 📋 **One menu in every game.** Swipe in from the left, or press the controller's middle button: pause, picture, speed, controls and saves, always in the same place.
- 🖼️ **Settings by what they do.** Picture, performance, controls, saves, storage. For every game, or for one.
- 🌡️ **Runs cooler if you want.** "Keep the phone cooler" for Windows games, frame limits, upscaling (FSR, Snapdragon GSR) and added frames with your own copy of Lossless Scaling.
- 📁 **One folder for each game.** Its files, saves, shaders and logs are together in `Games` on your phone, each in a folder that says what it is.
- 💾 **Your saves are yours.** Search this phone for the saves of your games, back them up, put them back.
- 🎨 **Six colours, three sets of sounds.** The icon on your home screen, the app and the menu over the game change together.

<div align="center">
<img src="docs/pictures/grid.png" width="560" alt="Home as a grid of covers">

<img src="docs/pictures/icon-bone.svg" width="64" alt="Bone"> <img src="docs/pictures/icon-orange.svg" width="64" alt="Orange"> <img src="docs/pictures/icon-lime.svg" width="64" alt="Lime"> <img src="docs/pictures/icon-sunset.svg" width="64" alt="Sunset"> <img src="docs/pictures/icon-ice.svg" width="64" alt="Ice"> <img src="docs/pictures/icon-red.svg" width="64" alt="Red">

<sub>Home as a grid, here with invented games.</sub>
</div>

## Disclaimer

**Allulator is an experimental, non-commercial, open-source tool.** It lets software you already have run on hardware it was not made for.

- **It does not hack anything.** It does not break into, unlock, jailbreak or change any console, computer, phone, account, store or online
  service, and it gives no way to do that.
- **It contains nothing that belongs to a console or system maker.** No games, none of their BIOS or firmware, no encryption keys, no system software.
  It does not say where to get them.
- **Piracy is not allowed.** The [terms of use](docs/TERMS.md) forbid using Allulator with games you did not buy, with cracked copies, or to get around
  copy protection. The app asks you to agree to this before it opens for the first time.
- **We take no responsibility for piracy or any other unlawful use.** That includes unlawful use, copying or modification of devices, software
  or services of Sony, Nintendo, Apple, Microsoft, Valve or anyone else. What you run, and whether the law where you live
  allows it, is your responsibility alone.
- **There is no warranty.** The software comes as it is. To the extent the law allows, the authors and contributors are not liable for damage of any
  kind: lost saves or data, a phone that overheats, an account that is banned, or anything else.
- **No connection to any company.** Allulator is not made, approved or supported by Sony, Nintendo, Apple, Microsoft, Valve, Razer or any
  publisher. All names and trademarks belong to their owners and are used only to say what the software works with.

If you hold rights to something and think it should not be here, please [open an issue](https://github.com/m4xmya/Allulator/issues).

## What you need

| | |
|---|---|
| **Phone** | 64-bit ARM, Android 13 or newer. The engines are developed on Snapdragon phones with an Adreno graphics chip; others may not work |
| **Memory and space** | A lot of both: large games need all the memory a phone has. The app takes several GB once it is set up, then each game its own size |
| **Games** | Your own, original copies |
| **PlayStation 2** | The BIOS file of your own console. The app asks for it at the first game |
| **PS Vita** | The two system files of your own console, for games from the shop. Homebrew needs none. Games must not be encrypted |
| **Nintendo 3DS** | Nothing else. Games must not be encrypted |
| **Nintendo DS** | Nothing else. Only games for the DSi alone, and encrypted copies, need the files of your own console |
| **Controller** | Optional. Xbox, PlayStation, Razer Kishi, and most others that Android knows |

## What it is made of

The app you see is Allulator's own: Kotlin, Jetpack Compose, one design for every screen. Running a game is the work of open-source projects
that are built in as services behind one interface. **Thank you to everyone who made them.**
Each system in detail: [supported systems](https://m4xmya.github.io/systems/).

| Games | How they run | Built on |
|---|---|---|
| **Windows** | Wine, with Box64 or FEX for the processor and DXVK for the graphics | [Winlator-Ludashi](https://github.com/StevenMXZ/Winlator-Ludashi), Winlator by brunodev85 |
| **Switch 2** | Natively on the phone's ARM processor, graphics on Vulkan | [Elden Native](https://github.com/0xm3trix/elden-native), [Banana Native](https://git.eden-emu.dev/Wick3dPhant0m/BananaNative), [nxnative](https://github.com/seedds/nxnative) |
| **Mac** (Apple silicon) | A native Mach-O loader, Metal translated to Vulkan | [Machlator](https://github.com/K1rAQu/Machlator) |
| **PlayStation** | Sony's processor recompiled for ARM, graphics on Vulkan. Starts with a free BIOS (OpenBIOS) | [SwanStation](https://github.com/libretro/swanstation) |
| **PlayStation 2** | The same, with the BIOS of your own console | [ARMSX2](https://github.com/ARMSX2/ARMSX2), built on [PCSX2](https://github.com/PCSX2/pcsx2) |
| **PSP** | The same, no BIOS needed | [PPSSPP](https://github.com/hrydgard/ppsspp) |
| **PS Vita** | Its ARM processor translated to the phone's, graphics on Vulkan. Still young: many games run, many do not yet | [Vita3K](https://github.com/Vita3K/Vita3K) |
| **Nintendo 64** | Its processor recompiled for ARM. Two ways to draw: sharp and fast, or exact on Vulkan | [Mupen64Plus-Next](https://github.com/libretro/mupen64plus-libretro-nx), with [GLideN64](https://github.com/gonetz/GLideN64) and [paraLLEl-RDP](https://github.com/Themaister/parallel-rdp-standalone) |
| **GameCube** | Its processor recompiled for ARM, graphics on Vulkan | [Dolphin](https://github.com/dolphin-emu/dolphin), in the [libretro](https://github.com/libretro/dolphin) form |
| **Nintendo DS** | Its two processors recompiled for ARM, both screens, touch and microphone. No BIOS needed | [melonDS DS](https://github.com/JesseTG/melonds-ds), built on [melonDS](https://github.com/melonDS-emu/melonDS) |
| **Nintendo 3DS** | Its processors recompiled for ARM, graphics on Vulkan, both screens and touch | [Azahar](https://github.com/azahar-emu/azahar), which carries Citra on |
| **Game Boy, Color and Advance** | No BIOS needed | [mGBA](https://github.com/mgba-emu/mgba) |
| **Android** | They are already at home: Allulator starts them and gets out of the way | |

Also in it: Ryujinx's shader translator, SPIRV-Cross, AMD FidelityFX Super Resolution, Snapdragon Game Super Resolution, libadrenotools, dav1d, libvpx and more. Covers come from
[SteamGridDB](https://www.steamgriddb.com), with your own key. Every project, its address and its licence: [`NOTICE.md`](NOTICE.md), and in the app under Settings, About.

```
app/            the window, the start-up, the merged manifest, the licence texts
shell/          every screen (Compose) and the model behind them
ui/             the theme, the colours and sounds, the rows of settings, the one menu that is over every game
core/           the interface an engine implements, settings as data, the library's index, controllers
engines/wine/   Winlator-Ludashi   (vendored; our bridge is in allulator/)
engines/nx/     Elden Native, with Banana Native 0.4.0 merged in (vendored)
engines/mac/    Machlator          (vendored)
engines/retro/  SwanStation, ARMSX2, PPSSPP, Vita3K, mGBA, melonDS DS, Mupen64Plus-Next, Dolphin and Azahar (vendored); the window, the library and the settings they share are in allulator/
tools/          checks that run in CI: the vendored code, collisions between the engines, "is this APK one app"
docs/           the plan, the terms of use, signing, the phone check
```

[`engines/PATCHES.md`](engines/PATCHES.md) lists every change to a vendored file.

## Build it

GitHub builds every push to `main`; the APK is under [Actions](https://github.com/m4xmya/Allulator/actions/workflows/build.yml), for people who are signed in. By hand: JDK 17 and the Android SDK with the NDK that
[`build.yml`](.github/workflows/build.yml) names, then

```
./gradlew :app:assembleStandardRelease :app:assembleLudashiRelease
```

The engines are compiled once for both. `-PspoofAppId=<name>` gives the second APK another name.

Without a signing key of your own the APK is signed with a debug key ([`docs/SIGNING.md`](docs/SIGNING.md)). What to try on a phone: [`docs/DEVICE_CHECK.md`](docs/DEVICE_CHECK.md).

## License

GPL-3.0, see [`LICENSE`](LICENSE). Each project in `engines/` keeps its own licence, see [`NOTICE.md`](NOTICE.md).
