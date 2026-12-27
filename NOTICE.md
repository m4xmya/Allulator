# Notices

Allulator is a combined work licensed under the **GNU General Public License v3.0** (see `LICENSE`).
It is built from the projects below. Each one keeps its own copyright and license file inside
`engines/`, and its own third-party notices.

| Engine | Upstream | Pinned commit | License | Its notices |
|---|---|---|---|---|
| Windows (`engines/wine`) | [StevenMXZ/Winlator-Ludashi](https://github.com/StevenMXZ/Winlator-Ludashi), a fork of Winlator Bionic and Winlator by brunodev85 | `88d076dbd3c8353d7282472670b3eef088b26368`, with 5.1 (`99a1bc0806f9f55ded755ffb972348840e12ad37`) merged into it | GPL-3.0 | `engines/wine/LICENSE`, `engines/wine/THIRD_PARTY_NOTICES.txt` |
| ↳ Gladio, an OpenGL driver (`engines/wine/app/src/main/assets/graphics_driver/gladio`) | [StevenMXZ/Gladio-Direct](https://github.com/StevenMXZ/Gladio-Direct) | `3dbd17fcb041970952d504df8f5738443a1040cb` | LGPL-2.1, with ucpp | `LICENSE.LGPL-2.1` and `LICENSE.ucpp` beside it |
| ↳ ZeroFG, added frames (fetched by the build) | [ZeroFGLabs/ZeroFG](https://github.com/ZeroFGLabs/ZeroFG) | `1e4b887c535d68d94051a9603026d04f60994e0b` | Apache-2.0 | `LICENSE` and `ATTRIBUTION.md` there |
| ↳ libadrenotools (`engines/wine/app/src/main/cpp/adrenotools`) | [Pipetto-crypto/libadrenotools](https://github.com/Pipetto-crypto/libadrenotools) | `8483dfdaa2abf97ee89ad0e5f337e7b508550c6b` | BSD-2-Clause | `engines/wine/app/src/main/cpp/adrenotools/LICENSE` |
| ↳↳ liblinkernsbypass (`…/adrenotools/lib/linkernsbypass`) | [Pipetto-crypto/liblinkernsbypass](https://github.com/Pipetto-crypto/liblinkernsbypass) | `b10d48548d608dfca38ffc449d0350335b2f3737` | BSD-2-Clause | `…/adrenotools/lib/linkernsbypass/LICENSE` |
| Switch 2 (`engines/nx`) | [0xm3trix/elden-native](https://github.com/0xm3trix/elden-native), built on Banana Native v0.3.54, with [Banana Native r0.4.0-preview](https://git.eden-emu.dev/Wick3dPhant0m/BananaNative) (`3b3805f29b14a73b9a6439ebe146bc70f9886d0b`, then its branch `android` up to `77f8aae713a80259a0fcd1df1ccf42acc40ef469`) merged into it, an Android port of [nxnative](https://github.com/seedds/nxnative) by seedds | `e615918ee4ebc62fe2eb3da34baa729ef2c81896` | MIT; Lossless Scaling frame generation and the shader translator are GPL-3.0-or-later | `engines/nx/LICENSE`, `engines/nx/runtime/LICENSE`, `engines/nx/runtime/android/NOTICE.md` |
| macOS (`engines/mac`) | [K1rAQu/Machlator](https://github.com/K1rAQu/Machlator) | `9bcc0bdd8352c08da1ed72db61d84aaa396318fb`, with 0.6.43 (`9510956117fadbbd5190c8187f993fb7275bfe41`) merged into it | MIT | `engines/mac/LICENSE`, `engines/mac/THIRD_PARTY_NOTICES.md` |
| PlayStation (`engines/retro/swanstation`) | [libretro/swanstation](https://github.com/libretro/swanstation), from DuckStation by Connor McLaughlin while it was GPL | `c79458aa0b1ec2b19705e4d1f2a9971db9b2590e` | GPL-3.0; OpenBIOS (from PCSX-Redux) is MIT | `engines/retro/swanstation/LICENSE`, `…/dep/*/LICENSE*` |
| PlayStation 2 (`engines/retro/armsx2`) | [ARMSX2/ARMSX2](https://github.com/ARMSX2/ARMSX2) 3.1, from [PCSX2](https://github.com/PCSX2/pcsx2) | `68122704675408cfb032120f91aada0998003a91` | GPL-3.0 | `engines/retro/armsx2/COPYING.GPLv3`, the licence files in `…/cpp/3rdparty/*` |
| PSP (`engines/retro/ppsspp`) | [hrydgard/ppsspp](https://github.com/hrydgard/ppsspp), after 2.0.2 | `29f0a23d470b160606fe0c25f0f663baa3b8d226` | GPL-2.0-or-later; FFmpeg is LGPL-2.1-or-later, aemu_postoffice GPL-3.0 | `engines/retro/ppsspp/LICENSE.TXT`, the licence files in `…/ext/*` |
| PS Vita (`engines/retro/vita3k`) | [Vita3K/Vita3K](https://github.com/Vita3K/Vita3K) | `28e62908b3f19c0b62533480067766b9a8028d97` | GPL-2.0-or-later; FFmpeg and substitute are LGPL-2.1-or-later | `engines/retro/vita3k/COPYING.txt`, the licence files in `…/external/*` |
| ↳ OpenSSL and curl, built by `engines/retro/allulator/cores/vita/libs.py` with [vcpkg](https://github.com/microsoft/vcpkg) | [openssl/openssl](https://github.com/openssl/openssl), [curl/curl](https://github.com/curl/curl) | vcpkg `77df67cfff9c12ccfdb52284e07c87c75092f723` | Apache-2.0, curl | `engines/retro/allulator/cores/vita/licenses/*` |
| Game Boy, Color and Advance (`engines/retro/mgba`) | [mgba-emu/mgba](https://github.com/mgba-emu/mgba) 0.11.0 | `bb030d631f60b0cfbc53e11573ae27916a7c6edf` | MPL-2.0; inih is BSD-3-Clause | `engines/retro/mgba/LICENSE` |
| Nintendo DS (`engines/retro/melonds-ds`) | [JesseTG/melonds-ds](https://github.com/JesseTG/melonds-ds) 1.4.0, with [melonDS](https://github.com/melonDS-emu/melonDS) | `f394adbacb5722ee97c1b37c8064da9a25818310` | GPL-3.0-or-later | `engines/retro/melonds-ds/LICENSE`, the licence files in `…/deps/*` |
| Nintendo 64 (`engines/retro/mupen64plus-next`) | [libretro/mupen64plus-libretro-nx](https://github.com/libretro/mupen64plus-libretro-nx), with [GLideN64](https://github.com/gonetz/GLideN64) and [paraLLEl-RDP](https://github.com/Themaister/parallel-rdp-standalone) | `8623e490a8773fcb6c10f424cebbdb0ac44e88ea` | GPL-2.0; paraLLEl-RDP is MIT, GNU Lightning LGPL-3.0-or-later | `engines/retro/mupen64plus-next/LICENSE`, the licence files of its parts beside it |
| GameCube (`engines/retro/dolphin`) | [libretro/dolphin](https://github.com/libretro/dolphin) 2612, from [Dolphin](https://github.com/dolphin-emu/dolphin) | `d53ba41be239378f32b449d3afb28ce0bd1baf8b` | GPL-2.0-or-later | `engines/retro/dolphin/COPYING`, the licence files in `…/Externals/*` |
| Nintendo 3DS (`engines/retro/azahar`) | [azahar-emu/azahar](https://github.com/azahar-emu/azahar) 2127.1.1, from Citra | `5f885223e336d9059835cc37255a3999f7dcb042` | GPL-3.0-or-later; FAAD2 is GPL-2.0-or-later, SoundTouch LGPL-2.1-or-later | `engines/retro/azahar/LICENSE.txt`, the licence files in `…/externals/*` |

How a Razer Kishi with Sensa HD motors takes its vibration (`core/src/main/java/com/allulator/core/KishiFrame.kt`) was found out by
[Mokomis/rumblebridge](https://github.com/Mokomis/rumblebridge) (MIT). The code here is Allulator's own.

[Raphix91/BananaNative](https://github.com/Raphix91/BananaNative) (`1d1f9fbf17635eb1260d7e8c587b85db9bce5598`) is not
vendored: it is an earlier copy of the same Banana Native engine that `engines/nx` contains, and every game profile it
has is also in `engines/nx/runtime/dm/games`.

`tools/verify_vendor.py` proves that the `vendor-import` commit holds exactly these upstream commits. What was merged came
after it: `engines/VENDOR.lock` pins it as "merged", and `engines/PATCHES.md` says how it was joined.
`git diff vendor-import HEAD -- engines/<name>` shows every change Allulator makes to an engine.

The nine console cores came later too, each with only the files its build needs. The lock's "cores" has their commits, their submodules' commits and a digest of
those files; `tools/verify_vendor.py` checks it at every build, and with `--upstream` it compares each file with its source.

## Not included

- No game files, keys, BIOS or firmware of a console maker. PlayStation 2 games need the BIOS of your own console; PlayStation games start with OpenBIOS, a free one. PS Vita games need the system files of your own console. The 3DS core comes without Nintendo's keys (`default_keys.h`) and the GameCube core without the Wii's, so 3DS games must not be encrypted and Wii games do not run. Allulator runs only games you own and dumped yourself.
- Two parts of Vita3K: `psvpfstools` and `zrif`, which open encrypted packages. They came without a licence, so nobody may ship them. Allulator installs only PS Vita games that are not encrypted.
- PS4 is not supported. Elden Native's own code for it is in the vendored tree, switched off, and no build of Allulator has it.
- Cover art comes from [SteamGridDB](https://www.steamgriddb.com) with your own API key. Allulator is not affiliated
  with SteamGridDB, Valve, Nintendo, Sony, Apple, Microsoft or any game publisher.
