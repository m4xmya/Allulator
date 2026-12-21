# Allulator

One Android launcher for four kinds of games, each on its own engine:

| Type | Engine | From |
|---|---|---|
| Windows | Wine + Box64 / FEX | Winlator-Ludashi |
| Switch 2 | native ARM64 host, graphics on Vulkan | Elden Native / Banana Native (nxnative) |
| PS4 (experimental, off by default) | native ARM64 runtime | Elden Native (Daedalus) |
| macOS (arm64) | native Mach-O loader, Metal on Vulkan | Machlator |

Home has three things: your games (grid or carousel), **+** to add a game, and **⚙** for settings.

> **Status: in development.** Nothing here is ready to install yet. The work follows
> [`docs/ALLULATOR_PLAN.md`](docs/ALLULATOR_PLAN.md), one small patch at a time.

## Layout

```
app/            the Allulator app: Home, Add game, Settings (Compose)
core/           the engine API every engine implements
engines/wine/   Winlator-Ludashi   (vendored, see NOTICE.md)
engines/nx/     Elden Native       (vendored)
engines/mac/    Machlator          (vendored)
tools/          checks that run in CI (vendor verification, collision audit)
docs/           the plan
```

## Requirements

- Android 13 or newer, a 64-bit ARM phone. The engines are developed on Snapdragon (Adreno) phones.
- Your own games. Allulator contains no game files.

## License

GPL-3.0. See [`LICENSE`](LICENSE) and [`NOTICE.md`](NOTICE.md) for every upstream project and its license.
