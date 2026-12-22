// Programs made ahead (DM_VK_PROG_AHEAD, vka_pso.c): what does not need Vulkan, so the unit test (dm/host/tests/t_android_ahead.c) can read it.
// A game sets a program (nvnProgramSetShaders) seconds before it first draws with it, and a draw names the rest of its pipeline's state only then. The stage
// libraries of a pipeline (pre-rasterization, fragment shader) take little of that state, so they are made from the program alone with the state most draws have,
// and the first draw links them. A draw with another state for a stage (a retyped vertex input, depth clamp) makes that stage's library as before
#ifndef VKA_AHEAD_H
#define VKA_AHEAD_H
#include <stdint.h>
#include <stddef.h>
#include <string.h>
#include "vka_gkey.h"
#include "vka_pwlist.h"

enum { VKA_AHEAD_GFX = 1, VKA_AHEAD_CS = 2 };   // DM_VK_PROG_AHEAD's bits: graphics stage libraries, compute pipelines
enum { VKA_AHEAD_TOPO_TRIANGLES = 3 /* VK_PRIMITIVE_TOPOLOGY_TRIANGLE_LIST */ };

// The key a program's stage libraries are made with, from a key the frame path asked for (seen: the run's attachment formats, depth convention and vertex input
// mode, which the libraries do not take or which do not change in a run): every field a draw's own bindings choose a shader module by is cleared (retyped vertex
// inputs and textures, the fragment variant, the alpha test, the geometry claim), and the stage state is the common one (filled polygons, no depth clamp, one
// sample, no alpha to coverage, no patches)
static inline void vka_ahead_key(const vka_gkey *seen, vka_gkey *out) {
    *out = *seen;
    out->vin_u = out->vin_s = 0;
    memset(out->tex_u, 0, sizeof out->tex_u); memset(out->tex_s, 0, sizeof out->tex_s);
    out->fs_variant = 0; out->alpha_func = 0; out->gs_fx = 0;
    out->poly_mode = 0; out->depth_clamp = 0; out->a2c = 0; out->samples = 1;
    if (out->patch_cp || out->topo == VKA_PW_TOPO_MAX) out->topo = VKA_AHEAD_TOPO_TRIANGLES;
    out->patch_cp = 0; out->tess_mode = 0;
}

// Whether a prewarm list (its records, without the header: vka_pso.c's loaded copy) has a record of these shaders: kind VKA_PW_GFX with the vertex and fragment keys,
// or VKA_PW_CS with the compute key (fs 0). Such a program's pipelines are made by the prewarm threads with the state its draws had: nothing to make ahead
static inline int vka_ahead_listed(const uint8_t *recs, size_t len, int kind, uint64_t k0, uint64_t fs) {
    for (size_t o = 0; recs && o + sizeof(pwrec) <= len;) {
        pwrec r; memcpy(&r, recs + o, sizeof r);
        size_t sz = vka_pw_size(&r); if (sz > len - o) break;
        if (r.kind == kind && r.key[0] == k0 && (kind == VKA_PW_CS || r.key[1] == fs)) return 1;
        o += sz;
    }
    return 0;
}

// A set of 64-bit keys that only grows (open addressing; cap a power of two, zeroed; 0 is not a key): 1 = added, 0 = there already or full (half the slots)
typedef struct { uint64_t *slot; uint32_t cap, n; } vka_ahead_set;
static inline int vka_ahead_add(vka_ahead_set *s, uint64_t k) {
    if (!k || !s->slot || !s->cap) return 0;
    uint32_t i = (uint32_t)((k * 0x9E3779B97F4A7C15ull) >> 40) & (s->cap - 1);
    while (s->slot[i]) { if (s->slot[i] == k) return 0; i = (i + 1) & (s->cap - 1); }
    if (s->n >= s->cap / 2) return 0;
    s->slot[i] = k; s->n++;
    return 1;
}
#endif
