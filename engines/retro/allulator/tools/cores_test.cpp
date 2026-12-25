// The rule for the cores of a console game's threads (host/cores.h): c++ -std=c++17 cores_test.cpp && ./a.out
#include "../host/cores.h"

#include <stdio.h>

using retro::CpuCore;

static int wrong;
static void is(const char* what, uint64_t got, uint64_t want) {
    if (got != want) { wrong++; printf("%s: %llx, not %llx\n", what, (unsigned long long)got, (unsigned long long)want); }
}

int main() {
    // Snapdragon 8 Elite Gen 5: six cores at 3.63 GHz and two at 4.61. No small ones, so Android chooses
    CpuCore elite[8];
    for (int c = 0; c < 8; c++) elite[c] = c < 6 ? CpuCore{3628800, 3628800} : CpuCore{4608000, 4608000};
    is("8 Elite Gen 5, cool", retro::gameCores(elite, 8, 0), 0);
    // the two fastest held at 1.02 GHz, as seen on a OnePlus 15 on 25 December 2026: the six others
    elite[6].allowed = elite[7].allowed = 1017600;
    is("the fastest held down", retro::gameCores(elite, 8, 0), 0x3f);
    elite[6].allowed = elite[7].allowed = 3000000;   // 83 % of the others
    is("not back yet", retro::gameCores(elite, 8, 0x3f), 0x3f);
    is("but not left out for that", retro::gameCores(elite, 8, 0), 0);
    elite[6].allowed = elite[7].allowed = 3300000;
    is("back", retro::gameCores(elite, 8, 0x3f), 0);
    // everything held down alike says nothing about one core
    for (auto& c : elite) c.allowed = 1113600;
    is("all held down", retro::gameCores(elite, 8, 0), 0);

    // Snapdragon 8 Gen 2: three small ones at 2.0 GHz, four at 2.8, one at 3.2
    CpuCore gen2[8];
    for (int c = 0; c < 8; c++) { const long k = c < 3 ? 2016000 : c < 7 ? 2803200 : 3187200; gen2[c] = {k, k}; }
    is("8 Gen 2", retro::gameCores(gen2, 8, 0), 0xf8);
    gen2[7].allowed = 1000000;
    is("8 Gen 2, its fastest held down", retro::gameCores(gen2, 8, 0xf8), 0x78);

    // Two fast ones and six small ones: two are too few for a console's threads
    CpuCore two[8];
    for (int c = 0; c < 8; c++) { const long k = c < 6 ? 1804800 : 2496000; two[c] = {k, k}; }
    is("two fast cores", retro::gameCores(two, 8, 0), 0);
    // a phone that hides its clocks
    CpuCore none[8] = {};
    is("nothing can be read", retro::gameCores(none, 8, 0), 0);
    gen2[7].allowed = 0;
    is("no limit can be read", retro::gameCores(gen2, 8, 0), 0xf8);
    printf("cores_test: %s\n", wrong ? "wrong" : "ok");
    return wrong;
}
