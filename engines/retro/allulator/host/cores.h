#pragma once
#include <stdint.h>

namespace retro {

/** One of the phone's cores: what its clock can reach, and what the phone allows it now, in kHz. */
struct CpuCore { long top, allowed; };

/**
 * The cores for the threads that carry the game, as bits: never the small ones (under three quarters of the best clock), and not the fastest ones while the phone holds
 * them below the others. 0 when it is better to leave the choice to Android: all cores are alike, or fewer than three would be left. Tested by tools/cores_test.cpp.
 * @param before the answer of the last time: a core that was left out comes back at nine tenths, so that a clock near the line changes nothing every few seconds
 */
inline uint64_t gameCores(const CpuCore* cores, int n, uint64_t before) {
    long top = 0, best = 0;
    for (int c = 0; c < n; c++) if (cores[c].top > top) top = cores[c].top;
    if (!top) return 0;
    uint64_t big = 0, open = 0;
    for (int c = 0; c < n; c++) if (cores[c].top * 4 >= top * 3) {
        big |= 1ull << c;
        if (cores[c].allowed > best) best = cores[c].allowed;
    }
    for (int c = 0; c < n; c++) {
        const bool was = !before || (before >> c & 1);
        if ((big >> c & 1) && (!cores[c].allowed || (was ? cores[c].allowed * 4 >= best * 3 : cores[c].allowed * 10 >= best * 9))) open |= 1ull << c;
    }
    const uint64_t use = __builtin_popcountll(open) >= 3 ? open : big;
    return __builtin_popcountll(use) < 3 || __builtin_popcountll(use) == n ? 0 : use;
}

}  // namespace retro
