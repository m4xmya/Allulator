# Notices

Allulator is a combined work licensed under the **GNU General Public License v3.0** (see `LICENSE`).
It is built from the projects below. Each one keeps its own copyright and license file inside
`engines/`, and its own third-party notices.

| Engine | Upstream | Pinned commit | License | Its notices |
|---|---|---|---|---|
| Windows (`engines/wine`) | [StevenMXZ/Winlator-Ludashi](https://github.com/StevenMXZ/Winlator-Ludashi), a fork of Winlator Bionic and Winlator by brunodev85 | `88d076dbd3c8353d7282472670b3eef088b26368` | GPL-3.0 | `engines/wine/LICENSE`, `engines/wine/THIRD_PARTY_NOTICES.txt` |
| ↳ libadrenotools (`engines/wine/app/src/main/cpp/adrenotools`) | [Pipetto-crypto/libadrenotools](https://github.com/Pipetto-crypto/libadrenotools) | `8483dfdaa2abf97ee89ad0e5f337e7b508550c6b` | BSD-2-Clause | `engines/wine/app/src/main/cpp/adrenotools/LICENSE` |
| ↳↳ liblinkernsbypass (`…/adrenotools/lib/linkernsbypass`) | [Pipetto-crypto/liblinkernsbypass](https://github.com/Pipetto-crypto/liblinkernsbypass) | `b10d48548d608dfca38ffc449d0350335b2f3737` | BSD-2-Clause | `…/adrenotools/lib/linkernsbypass/LICENSE` |
| Switch 2 (`engines/nx`) | [0xm3trix/elden-native](https://github.com/0xm3trix/elden-native), built on Banana Native v0.3.54, with [Banana Native r0.4.0-preview](https://git.eden-emu.dev/Wick3dPhant0m/BananaNative) (`3b3805f29b14a73b9a6439ebe146bc70f9886d0b`) merged into it, an Android port of [nxnative](https://github.com/seedds/nxnative) by seedds | `e615918ee4ebc62fe2eb3da34baa729ef2c81896` | MIT; Lossless Scaling frame generation and the shader translator are GPL-3.0-or-later | `engines/nx/LICENSE`, `engines/nx/runtime/LICENSE`, `engines/nx/runtime/android/NOTICE.md` |
| macOS (`engines/mac`) | [K1rAQu/Machlator](https://github.com/K1rAQu/Machlator) | `9bcc0bdd8352c08da1ed72db61d84aaa396318fb` | MIT | `engines/mac/LICENSE`, `engines/mac/THIRD_PARTY_NOTICES.md` |

[Raphix91/BananaNative](https://github.com/Raphix91/BananaNative) (`1d1f9fbf17635eb1260d7e8c587b85db9bce5598`) is not
vendored: it is an earlier copy of the same Banana Native engine that `engines/nx` contains, and every game profile it
has is also in `engines/nx/runtime/dm/games`.

`tools/verify_vendor.py` proves that the `vendor-import` commit holds exactly these upstream commits. Banana Native r0.4.0-preview came
after it: `engines/VENDOR.lock` pins it as "merged", and `engines/PATCHES.md` says how the two were joined.
`git diff vendor-import HEAD -- engines/<name>` shows every change Allulator makes to an engine.

## Not included

- No game files, keys or firmware of any kind. Allulator runs only games you own and dumped yourself.
- PS4 is not supported. Elden Native's own code for it is in the vendored tree, switched off, and no build of Allulator has it.
- Cover art comes from [SteamGridDB](https://www.steamgriddb.com) with your own API key. Allulator is not affiliated
  with SteamGridDB, Valve, Nintendo, Sony, Apple, Microsoft or any game publisher.
