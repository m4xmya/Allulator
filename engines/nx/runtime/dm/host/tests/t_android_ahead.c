// Programs made ahead (dm/gfx/vk_android/vka_ahead.h, DM_VK_PROG_AHEAD): the key a program's stage libraries are made with (vka_ahead_key), whether the prewarm
// list already has a record of a program's shaders (vka_ahead_listed), and the set of programs handed in (vka_ahead_add)
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include "../../gfx/vk_android/vka_ahead.h"

static int fails;
#define CHECK(c, ...) do { if (!(c)) { fails++; printf("FAIL %s:%d: ", __FILE__, __LINE__); printf(__VA_ARGS__); printf("\n"); } } while (0)

static size_t put(uint8_t *b, size_t o, int kind, uint64_t k0, uint64_t k1, uint32_t klen) {
    pwrec r; memset(&r, 0, sizeof r); r.kind = (uint8_t)kind; r.klen = klen; r.key[0] = k0; r.key[1] = k1;
    memcpy(b + o, &r, sizeof r); memset(b + o + sizeof r, 0xab, (klen + 7) & ~7u);
    return o + vka_pw_size(&r);
}

int main(void) {
    vka_gkey seen, k; memset(&seen, 0, sizeof seen);
    seen.cfmt[0] = 37; seen.dfmt = 126; seen.ncolor = 1; seen.samples = 4; seen.topo = VKA_PW_TOPO_MAX; seen.patch_cp = 3; seen.tess_mode = 1;
    seen.poly_mode = 1; seen.depth_clamp = 1; seen.a2c = 1; seen.gl_depth = 1; seen.fs_variant = 4; seen.alpha_func = 5; seen.gs_fx = 1;
    seen.vin_u = 6; seen.vin_s = 8; seen.tex_u[4] = 3; seen.tex_s[0] = 1; seen.att[0].en = 1; seen.att[0].src = 6; seen.vin_static = 0; seen.logic_en = 1; seen.logic_op = 3;
    vka_ahead_key(&seen, &k);
    CHECK(k.cfmt[0] == 37 && k.dfmt == 126 && k.ncolor == 1 && k.gl_depth == 1 && k.att[0].en == 1 && k.att[0].src == 6 && k.logic_en == 1 && k.logic_op == 3, "the run's formats, depth convention and blend stay");
    CHECK(k.samples == 1 && !k.poly_mode && !k.depth_clamp && !k.a2c, "stage state: samples %u poly %u clamp %u a2c %u", k.samples, k.poly_mode, k.depth_clamp, k.a2c);
    CHECK(!k.fs_variant && !k.alpha_func && !k.gs_fx && !k.vin_u && !k.vin_s && !k.tex_u[4] && !k.tex_s[0], "the fields that pick another module are cleared");
    CHECK(k.topo == VKA_AHEAD_TOPO_TRIANGLES && !k.patch_cp && !k.tess_mode, "a patch draw's key becomes a triangle list: topo %u patch %u mode %u", k.topo, k.patch_cp, k.tess_mode);
    uint8_t ok_bytes[sizeof k]; memcpy(ok_bytes, &k, sizeof k);
    { pwrec r; memset(&r, 0, sizeof r); r.kind = VKA_PW_GFX; r.klen = offsetof(vka_gkey, va); r.key[0] = 1; r.key[1] = 2;
      CHECK(vka_pw_rec_ok(&r, ok_bytes), "the key made ahead is one the prewarm list would take"); }
    memset(&seen, 0, sizeof seen); seen.samples = 1; seen.topo = 4; vka_ahead_key(&seen, &k);
    CHECK(k.topo == 4, "another topology stays: %u", k.topo);

    uint8_t recs[1024]; size_t n = 0;
    n = put(recs, n, VKA_PW_GFX, 0x11, 0x22, 64);
    n = put(recs, n, VKA_PW_CS, 0x33, 0, 0);
    n = put(recs, n, VKA_PW_MESH, 0x44, 0x55, 61);
    n = put(recs, n, VKA_PW_GFX, 0x66, 0x77, 992 < sizeof(vka_gkey) ? 992 : (uint32_t)sizeof(vka_gkey) > 600 ? 600 : 64);
    CHECK(vka_ahead_listed(recs, n, VKA_PW_GFX, 0x11, 0x22) && vka_ahead_listed(recs, n, VKA_PW_GFX, 0x66, 0x77), "a listed pair is found, the last record too");
    CHECK(!vka_ahead_listed(recs, n, VKA_PW_GFX, 0x11, 0x77) && !vka_ahead_listed(recs, n, VKA_PW_GFX, 0x22, 0x11), "another pairing of listed shaders is not listed");
    CHECK(vka_ahead_listed(recs, n, VKA_PW_CS, 0x33, 0) && !vka_ahead_listed(recs, n, VKA_PW_CS, 0x11, 0), "compute by its key, and only compute records");
    CHECK(!vka_ahead_listed(recs, n, VKA_PW_GFX, 0x44, 0x55), "a mesh record is not a vertex + fragment program's");
    CHECK(!vka_ahead_listed(NULL, 0, VKA_PW_GFX, 0x11, 0x22) && !vka_ahead_listed(recs, 0, VKA_PW_GFX, 0x11, 0x22), "no list: nothing listed");
    CHECK(!vka_ahead_listed(recs, n - 8, VKA_PW_GFX, 0x66, 0x77), "a record cut short at the end is not read");

    uint64_t slots[16]; memset(slots, 0, sizeof slots); vka_ahead_set s = {slots, 16, 0};
    CHECK(vka_ahead_add(&s, 5) && !vka_ahead_add(&s, 5) && vka_ahead_add(&s, 5 + 16) && !vka_ahead_add(&s, 0), "added once, 0 refused");
    for (uint64_t i = 100; i < 106; i++) CHECK(vka_ahead_add(&s, i), "key %llu", (unsigned long long)i);
    CHECK(s.n == 8 && !vka_ahead_add(&s, 999) && !vka_ahead_add(&s, 5), "full at half the slots: %u", s.n);
    vka_ahead_set none = {NULL, 0, 0}; CHECK(!vka_ahead_add(&none, 1), "no slots: nothing added");

    printf(fails ? "t_android_ahead: %d FAILED\n" : "t_android_ahead: ok\n", fails);
    return fails != 0;
}
