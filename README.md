# Allulator

One Android app that plays your Windows, Switch 2 and Mac games. One library, one way to add a game, one set of settings.

- **Your games, together.** A grid or a carousel, by touch or with a controller.
- **Add a game** by picking its file or folder. Allulator finds out what it is.
- **Settings by what they do:** picture, performance, controls, saves, storage. For every game, or for one.

**You bring your own games.** Allulator contains no games, keys or firmware, does not help to find any, and does not support piracy or
games from unofficial, untrusted sources. The app asks you to agree to this before it opens.

> **Status: in development, for testing.** What is done and what is not: [`docs/ALLULATOR_PLAN.md`](docs/ALLULATOR_PLAN.md).
> What to try on a phone: [`docs/DEVICE_CHECK.md`](docs/DEVICE_CHECK.md).

## How it works

Allulator's own code is the app you see. The work of running a game is done by open-source projects, built in as libraries behind one
interface (`core/.../GameEngine.kt`):

| Games | Engine | From |
|---|---|---|
| Windows | Wine with Box64 / FEX | [Winlator-Ludashi](https://github.com/StevenMXZ/Winlator-Ludashi), Winlator |
| Switch 2 | native ARM64 host, graphics on Vulkan | [Elden Native](https://github.com/0xm3trix/elden-native), Banana Native, [nxnative](https://github.com/seedds/nxnative) |
| Mac (Apple silicon) | native Mach-O loader, Metal on Vulkan | [Machlator](https://github.com/K1rAQu/Machlator) |
| PS4 (experimental, not in normal builds) | native ARM64 runtime | Elden Native (Daedalus) |

```
app/            the window, the start-up, the merged manifest, the licence texts
shell/          every screen (Compose) and the model behind them
core/           the interface an engine implements, settings as data, the library's index
engines/wine/   Winlator-Ludashi   (vendored, see NOTICE.md; our bridge is in allulator/)
engines/nx/     Elden Native       (vendored)
engines/mac/    Machlator          (vendored)
tools/          checks that run in CI (vendor verification, collision audit, "is this APK one app")
docs/           the plan, signing, the phone check
```

`engines/PATCHES.md` lists every change to a vendored file.

## Requirements

Android 13 or newer on a 64-bit ARM phone. The engines are developed on Snapdragon (Adreno) phones. Not affiliated with Microsoft, Nintendo,
Apple, Sony, Valve or any game publisher.

## License

GPL-3.0. See [`LICENSE`](LICENSE), and [`NOTICE.md`](NOTICE.md) for every upstream project and its license.
