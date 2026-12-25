# License of this folder: GPL-3.0-or-later

The optional Hexagon backend uses 14 unmodified host files in `hexagon/` from
[DroidDeck 174833d](https://github.com/Droid-Deck/DroidDeck/tree/174833df740d93871a39d3d227bb2993a79a392f/app/src/main/cpp/framegen/lsfg/npu)
by daniel-h-0 and contributors, excluding the compositor-specific pipe. The corresponding
[lsfg-hexagon source](https://github.com/daniel-h-0/lsfg-hexagon/tree/a931d0b05e6b8ed8520fa049ba0417f491e493a2)
includes the DSP implementation and its build script. The Vulkan bridge in `lsfg_hex.c`
targets the Tier 2 protocol. The HUD protection option uses the [BacterIA model](https://github.com/Droid-Deck/DroidDeck/blob/174833df740d93871a39d3d227bb2993a79a392f/docs/third-party/bacteria/README.md)
by hy300leosquizz-ctrl, distributed under the [MIT license](../../../../android/app/src/main/assets/licenses/BacterIA.txt). The flow presets and thermal policy draw on
[DroidDeck's frame generator](https://github.com/Droid-Deck/DroidDeck/tree/174833df740d93871a39d3d227bb2993a79a392f/app/src/main/cpp/framegen/lsfg).
The application reads model parameters from the player's own Lossless.dll.

The original GPU backend is a C port of the Lossless Scaling frame generation (LSFG) of [Eden](https://git.eden-emu.dev/eden-emu/eden)
(`src/video_core/frame_gen/{lossless_dll,lsfg_translate}.cpp`, `src/video_core/renderer_vulkan/present/{frame_gen_pacer,lsfg_*}.cpp`), which builds on
[lsfg-vk](https://github.com/PancakeTAS/lsfg-vk). Both are licensed GPL-3.0-or-later, and so is this folder: each file keeps its SPDX copyright lines
(Eden Emulator Project 2026, lsfg-vk 2025). The full license text is [COPYING](COPYING).

The rest of nxnative is MIT ([LICENSE](../../../../LICENSE)). Both the Android host (`android/host/CMakeLists.txt`) and the aarch64 Linux host
(`linux/host/CMakeLists.txt`) link these files by default (`NX_LSFG`), and a `libnxhost.so`, Linux `nxhost`, or APK built with them is a combined work under
GPL-3.0-or-later as a whole; see [android/NOTICE.md](../../../../android/NOTICE.md). Built with `-DNX_LSFG=OFF` (Gradle `-PnxLsfg=false`), none of this folder
(including `dxbc/`) is in it.

The shaders are not here and never are: they are read at run time from the user's own local copy of `Lossless.dll` (Lossless Scaling, proprietary), which is not
part of this repository or of any APK. When a Lossless Scaling 4 DLL carries DXBC instead of precompiled FP16 SPIR-V twins, the DXBC resources are translated to
SPIR-V in memory on load (no translated-module disk cache); only the Vulkan driver's compiled pipeline cache (`lsfg-<driver>.vkpc`, `lsfg_chain.c`) is written locally.

| File | Provenance & license |
|---|---|
| `lsfg_dll.c` | Eden `frame_gen/lossless_dll.cpp`, `frame_gen/lsfg_translate.cpp` (GPL-3.0-or-later; no translated-module disk cache), extended with in-memory DXBC fallback for Lossless Scaling 4 |
| `lsfg_dxbc.h`, `lsfg_dxbc.cpp` | Thin C/C++ bridge calling `dxbc`'s `DxbcReader` / `DxbcModule::compile` API (GPL-3.0-or-later; approach follows `lsfg-vk`'s `src/extract/trans.cpp` and [WinNative PR #697](https://github.com/WinNative-Emu/WinNative/pull/697), written directly against `dxbc` without copying GPL-3.0-only code) |
| `lsfg_pacer.c` | Eden `present/frame_gen_pacer.cpp` (GPL-3.0-or-later) |
| `lsfg_chain.c` | Eden `present/lsfg_common.cpp`, `lsfg_chain.cpp`, `lsfg_mipmaps.cpp`, `lsfg_alpha.cpp`, `lsfg_beta.cpp`, `lsfg_gamma.cpp`, `lsfg_delta.cpp`, `lsfg_generate.cpp` (GPL-3.0-or-later) |
| `lsfg.h` | the headers of those (GPL-3.0-or-later) |
| `dxbc/` | Unmodified copy of the 57 source/header/build/doc files from [GameNative/dxbc](https://github.com/GameNative/dxbc) at commit `78ab59a8aaeb43cd1b0a5e91ba86722433a10b78` (only `.gitignore` and `.gitmodules` omitted): a standalone extraction of [DXVK](https://github.com/doitsujin/dxvk) 2.6.2 by PancakeTAS under the **zlib/libpng license** ([dxbc/LICENSE.md](dxbc/LICENSE.md), Copyright 2017–2023 Philip Rebohle, Joshua Ashton, Robin Kertels, Jeffrey Ellison) |
| `dxbc/include/spirv/thirdparty/{spirv.hpp,GLSL.std.450.h}` | Bundled Khronos SPIR-V headers (Copyright 2014–2024 The Khronos Group Inc., MIT-style Khronos license preserved verbatim in each header) |
