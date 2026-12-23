// The background pipeline compiles' gate (vka_pso.c gate_enter / gate_leave), free of Vulkan so the Mac's unit tests (dm/host/tests/t_android_psogate.c) can check it.
// Three kinds of thread compile pipelines off the frame path: the asynchronous threads (DM_VK_PSO_ASYNC: pipelines a draw is waiting for, its draws skipped until made),
// the optimizer (vk-psopt: the optimized twin of a linked pipeline that already draws) and the prewarm threads (keys of earlier runs no draw has asked for yet). The
// first kind is the frame's; the other two are speculative. Until 2026-11-11 they shared one mutex on Turnip (g_pw_one, issue #127 / #132): one compile at a time,
// whatever the phone's memory, and a frame's pipeline queued behind hundreds of prewarm keys (Ocarina of Time's Castle Town market: 431 pipelines queued, 280 draws a
// frame skipped for minutes while 'vk-psoasync' and 'vk-prewarm' took turns). The gate instead:
//  - admits as many compiles as the phone's memory allows (vkpg_slots): one always, more while MemAvailable and the memory maps' headroom have room for them, up to
//    DM_VK_PSO_SLOTS (vkpg_cap_default: one on Turnip, where more lost the device)
//    (a compile takes the driver hundreds of MB, and Turnip's compiler thousands of maps: three long ones took 58,619 of 65,530);
//  - serves the frame's compiles first: a speculative compile starts only while no frame compile waits (vkpg_may_enter);
//  - lets a shader known to compile long (the .heavy list) run alone, as pw_heavy_hold did, without letting two of them pass at once.
#ifndef VKA_PSOGATE_H
#define VKA_PSOGATE_H
#include <stdint.h>
#include <stdio.h>
#include <string.h>
#ifdef _WIN32
#include <io.h>
#define vkpg_unlink_ _unlink
#else
#include <unistd.h>
#define vkpg_unlink_ unlink
#endif

enum { VKPG_CAP = 4,                // DM_VK_PSO_SLOTS default: compiles at once at most (vkpg_cap_default: 1 on Turnip)
       VKPG_CAP_MAX = 8,            // ... and the most it may ask for
       VKPG_MEM_FREE_MB = 2048,     // MemAvailable under which only one compile runs (DM_VK_PREWARM_MEM_MB's default: the share the game and the system keep) ...
       VKPG_MEM_PER_MB = 512,       // ... and above it one more for each of these (a compile's share of the driver's memory, hundreds of MB)
       VKPG_MAPS_BUDGET_PCT = 75,   // the memory maps' budget (vka_mapbudget.h VKMB_BUDGET_PCT, where compaction starts) ...
       VKPG_MAPS_PER = 10000,       // ... and the maps one more compile may take below it (three long Turnip compiles took ~14,000 each outside the guest block)
       VKPG_SPEC_PCT = 50 };        // a speculative compile (prewarm, optimizer) starts only under this share of vm.max_map_count (vkpg_spec_ok)

// Compiles that may run at once: at least 1 (the frame's pipelines must go on), at most cap; avail_mb 0 = MemAvailable not known, maps_max <= 0 or maps < 0 = the maps
// not known: that bound is not applied
static inline int vkpg_slots(uint64_t avail_mb, long maps, long maps_max, int cap) {
    if (cap < 1) cap = 1;
    if (cap > VKPG_CAP_MAX) cap = VKPG_CAP_MAX;
    int n = cap;
    if (avail_mb) {
        int m = avail_mb <= VKPG_MEM_FREE_MB ? 1 : 1 + (int)((avail_mb - VKPG_MEM_FREE_MB) / VKPG_MEM_PER_MB);
        if (m < n) n = m;
    }
    if (maps_max > 0 && maps >= 0) {
        long room = maps_max * VKPG_MAPS_BUDGET_PCT / 100 - maps;
        long m = room <= 0 ? 1 : 1 + room / VKPG_MAPS_PER;
        if (m < n) n = (int)m;
    }
    return n < 1 ? 1 : n;
}

// Whether a speculative compile (one no draw waits for: prewarm of earlier runs' keys, the optimizer's twin) may start at maps of max (the last count; max <= 0 or maps < 0:
// not known, allowed). Their drivers' compilers leave maps behind that do not come back (Qualcomm's: #338, Adreno 830, Ocarina of Time: prewarm of compute shaders took the
// process from 12,000 to 49,000 maps outside the guest block while the count never fell, 13,000 blocks of ~73 KB from the allocator's own mappings; Turnip's: one long
// compile adds up to ~28,000, 43 % of the limit, which is why the cap is half: a compile that starts under it has room to finish). The frame's own compiles are not held:
// a draw waits for them. A cause in the driver, not the host (docs/reference/memory.md "Driver compiles leave memory maps behind"); this only stops work nobody asked for
static inline int vkpg_spec_ok(long maps, long max, int pct) { return max <= 0 || maps < 0 || pct <= 0 || maps * 100 < (long)pct * max; }   // (pct: DM_VK_SPEC_MAPS_PCT, VKPG_SPEC_PCT by default; 0 = never held)

// DM_VK_PSO_SLOTS's default by driver (driverID): one on Turnip (VK_DRIVER_ID_MESA_TURNIP), as g_pw_one ran them before 2026-11-11. With the gate at 4 slots Mario Kart
// World lost the device on Turnip V39 twice in two runs (frames 484 and 416, `submission N: -4`), and ran on with DM_VK_PSO_SLOTS=1; the cause is not known (open in
// docs/reference/rendering.md), so Turnip keeps one background compile at a time until it is
static inline int vkpg_cap_default(int turnip) { return turnip ? 1 : VKPG_CAP; }

// The asynchronous threads' queue (vka_pso.c as_main): which job a thread takes next. Turnip compiles a library part of most shaders in tens of milliseconds and of a
// few in 1.6-3.8 s (Ocarina of Time's Castle Town market, cold: 58 of ~270 libraries took 120 of 125 s of library time, pixel shaders of 99-130 KB SPIR-V and vertex
// shaders of 88-92 KB; those under 70 KB took 25-170 ms). Taken in arrival order, every slow one held the hundreds queued behind it (605 queued, 170 made in 140 s on
// one compile at a time). So a thread takes the job of least predicted cost (its shaders' SPIR-V bytes; a shader in .heavy last), except that the oldest job takes its
// turn once it has waited fair_ns and the cheapest picks have had at least as much compile time as the oldest ones (credit: compile ns of cheapest picks minus those of
// oldest picks). A burst of cheap pipelines is made at once, and the slow ones still get at least half of the compile time while they wait.
static inline int vkpg_take_oldest(uint64_t oldest_wait_ns, uint64_t fair_ns, int64_t credit) { return oldest_wait_ns >= fair_ns && credit >= 0; }

// The gate's state (the caller's lock): compiles running, how many of them are of a known long shader, and the threads waiting (not counting the one asking)
typedef struct { int busy, heavy_busy, frame_wait, frame_heavy_wait, spec_wait, spec_heavy_wait; } vkpg_state;

// Whether a thread may start its compile now. frame: a pipeline a draw waits for (else speculative); heavy: its shader is known to compile long (.heavy).
//  - a known long compile runs alone: none starts beside it, and it starts only once the others are done; no new compile starts while one of the frame's waits for that;
//  - a frame compile starts while a slot is free;
//  - a speculative one only while no frame compile waits and no long one waits to run alone
static inline int vkpg_may_enter(const vkpg_state *s, int slots, int frame, int heavy) {
    if (slots < 1) slots = 1;
    if (s->heavy_busy > 0) return 0;
    if (!frame && (s->frame_wait > 0 || s->frame_heavy_wait > 0)) return 0;
    if (heavy) return s->busy == 0;
    if (s->frame_heavy_wait > 0) return 0;   // draining for the frame's long one
    if (!frame && s->spec_heavy_wait > 0) return 0;
    return s->busy < slots;
}

// Which graphics draws wait (bounded, DM_VK_PSO_WAIT_MS) for an unbuilt pipeline under DM_VK_PSO_ASYNC instead of being skipped: any draw whose outputs later passes
// or later frames read, or that paints the opaque scene surface over the cleared/sky background. Only a blended single-target draw on a full-size target with no memory,
// depth/stencil or discard side effects (a translucent particle, decal or overlay whose absence costs one frame of that object alone) is skipped while compiling
enum { VKPG_SMALL_TARGET_PX = 960 * 540 };
enum { VKPG_WAIT_NONE = 0, VKPG_WAIT_MEM, VKPG_WAIT_DISCARD, VKPG_WAIT_DS, VKPG_WAIT_MRT, VKPG_WAIT_OFFSCREEN, VKPG_WAIT_OPAQUE };
static inline int vkpg_draw_waits(int writes_mem, int rast_discard, int writes_ds, int writes_opaque, uint32_t ncolor_written, uint32_t target_w, uint32_t target_h) {
    if (writes_mem) return VKPG_WAIT_MEM;
    if (rast_discard) return VKPG_WAIT_DISCARD;
    if (writes_ds) return VKPG_WAIT_DS;
    if (ncolor_written > 1) return VKPG_WAIT_MRT;
    if (target_w && target_h && (uint64_t)target_w * target_h <= VKPG_SMALL_TARGET_PX) return VKPG_WAIT_OFFSCREEN;
    if (writes_opaque) return VKPG_WAIT_OPAQUE;
    return VKPG_WAIT_NONE;
}
static inline const char *vkpg_wait_why(int w) {
    switch (w) {
    case VKPG_WAIT_MEM: return "shader memory write";
    case VKPG_WAIT_DISCARD: return "rasterizer discard";
    case VKPG_WAIT_DS: return "depth/stencil write";
    case VKPG_WAIT_MRT: return "multiple colour targets";
    case VKPG_WAIT_OFFSCREEN: return "small offscreen target";
    case VKPG_WAIT_OPAQUE: return "opaque colour";
    default: return "none";
    }
}

// The frame's wait budget (DM_VK_PSO_WAIT_FRAME_MS, vka_pso.c psow_budget): how many ms a draw may still wait for its pipeline (vkpg_draw_waits) in this frame, given the
// frame's waits so far (used_ns) and the per-pipeline bound wait_ms. budget_ms 0 = no frame budget (wait_ms). 0 = none left: the draw is skipped and its pipeline queued, as
// without a wait. Without a budget, the waits of a scene's first frame add up: Fast Fusion's race-open frame took 4.1 s with ~70 waits on Qualcomm's driver (1.1 s skipping)
static inline int vkpg_wait_budget(uint64_t used_ns, int budget_ms, int wait_ms) {
    if (wait_ms <= 0) return 0;
    if (budget_ms <= 0) return wait_ms;
    uint64_t b = (uint64_t)budget_ms * 1000000ull;
    if (used_ns >= b) return 0;
    uint64_t left = (b - used_ns + 999999ull) / 1000000ull;
    return left < (uint64_t)wait_ms ? (int)left : wait_ms;
}

// The pipeline cache saver's debounce (vka_pso.c vka_pso_save / saver_main): how many nanoseconds remain before a pending save (slow = 1: a compile over 1 s asked for
// DM_VK_PCACHE_SAVE_SLOW_S, else DM_VK_PCACHE_SAVE_S) may run after the last save at last_ns (0: no save yet, due at once). A save requested during the debounce waits
// for the remainder on the saver thread instead of being dropped
static inline uint64_t vkpg_save_wait_ns(uint64_t now_ns, uint64_t last_ns, int slow, int slow_s, int norm_s) {
    if (!last_ns) return 0;
    int s = slow ? slow_s : norm_s;
    if (s < 1) s = 1;
    uint64_t period = (uint64_t)s * 1000000000ull;
    return now_ns >= last_ns && now_ns - last_ns < period ? period - (now_ns - last_ns) : 0;
}

// The gate as a compile that asks to enter sees it while `late` waited compiles go on outside it. A compile a draw or dispatch waits for starts at once on its
// own thread, whatever the gate holds (vka_pso.c csw_wait: holding it would turn the wait into a skipped draw). One whose wait ran out is from then on
// a background compile like the gate's, of up to seconds, and it counts as one: until 2026-12-14 it did not, and on Ocarina of Time (Adreno 840, a save's load,
// MemAvailable 2.4-3.0 GB) five pipelines were being made at once while memory gave the gate one to three slots. The compiles the gate lets in wait for it; the
// waited ones are never held
static inline vkpg_state vkpg_with_late(const vkpg_state *s, int late) { vkpg_state o = *s; if (late > 0) o.busy += late; return o; }

// An asynchronous thread's pick at the gate (vka_pso.c as_main), asked before the job leaves the queue: s is the gate without this thread's own standing among its
// waiters; heavy: the picked job's shader is in .heavy; due: the pick is the oldest job taking its turn (vkpg_take_oldest), or the queue runs in arrival order.
//  - VKPG_AS_TAKE: it may start now (vkpg_may_enter): the thread takes it off the queue;
//  - VKPG_AS_WAIT: it stays queued and the thread stands as a frame compile that waits (speculative compiles hold, the frame's other ones go on). A newer job that
//    is cheaper, or one a draw must have, is picked ahead of it meanwhile, and a draw that must wait takes it straight from the queue (as_steal);
//  - VKPG_AS_DRAIN: a long compile whose turn has come: it stays queued and the thread stands as a long frame compile that waits, so no new compile starts and the
//    running ones drain for it.
enum { VKPG_AS_TAKE = 0, VKPG_AS_WAIT = 1, VKPG_AS_DRAIN = 2 };
static inline int vkpg_as_pick(const vkpg_state *s, int slots, int heavy, int due) {
    if (vkpg_may_enter(s, slots, 1, heavy)) return VKPG_AS_TAKE;
    return heavy && due ? VKPG_AS_DRAIN : VKPG_AS_WAIT;
}

// Whether a render target was drawn in one of the two frames before frame f (vka_draw.c pass_redrawn, vka_rt_redrawn): a pass of such targets may leave a draw out
// while its pipeline is made in the background, and a target drawn once and kept must have every draw. wr_frame: the frame of the image's last GPU write; wr_prev:
// the frame of the write before that frame's (vka_tex.c vka_img_written moves them at the pass's own write). Asked after that move, wr_frame is f and wr_prev
// decides. Asked before it (the mesh look-ahead runs before its draws' pass opens), wr_frame is still an earlier frame's and decides, unless another pass has
// written the image in this frame already. have 0: the target has no image yet; shadow: a block-compressed texture, drawn through a shadow image whose history is
// not the texture's own. Both say no: the draw waits for its pipeline
static inline int vkpg_target_redrawn(int have, int shadow, uint64_t wr_frame, uint64_t wr_prev, uint64_t f) {
    if (!have || shadow) return 0;
    uint64_t prev = wr_frame == f ? wr_prev : wr_frame;
    return prev && prev <= f && f - prev <= 2;
}

// A mesh draw through compute whose compute pipelines are not all there (vka_memu_draw.inc): 1 when it is left out for a pipeline being made in the background,
// 0 when one of them is missing for another cause (the driver refused it, no layout), which counts as a shader the device refused (vka_skipwarn.h). have_*: the
// pipeline is there; wait_*: it is being made in the background; task 0: the draw has no task shader
static inline int vkpg_memu_waits(int have_m, int wait_m, int task, int have_t, int wait_t) {
    if (!have_m && !wait_m) return 0;
    if (task && !have_t && !wait_t) return 0;
    return (!have_m && wait_m) || (task && !have_t && wait_t);
}

// Why a pass's target is not one "drawn in one of the two frames before" (vkpg_target_redrawn's no): it was never drawn (a new target: its first frame), or it was,
// longer ago. Asked after the pass's own write moved the history
enum { VKPG_T_REDRAWN = 0, VKPG_T_NEW = 1, VKPG_T_GAP = 2 };
static inline int vkpg_target_class(uint64_t wr_frame, uint64_t wr_prev, uint64_t f) {
    uint64_t prev = wr_frame == f ? wr_prev : wr_frame;
    if (!prev) return VKPG_T_NEW;
    return prev <= f && f - prev <= 2 ? VKPG_T_REDRAWN : VKPG_T_GAP;
}
// DM_VK_PSO_NEW_TARGET=1: a new target's first frame counts as a frame of a target drawn every frame when the target is one layer of a two-dimensional image.
static inline int vkpg_new_target_skips(int on, int cls, uint32_t layers, uint32_t depth) { return on && cls == VKPG_T_NEW && layers <= 1 && depth <= 1; }
// The guard of that rule. An image whose first frame left draws out (lack: that frame; 0 none) and that is bound for reading later than the frame after, not
// drawn again since (wr_frame is still that frame), is a target the game drew once and kept: it lacks those draws for as long as the game reads it.
static inline int vkpg_lack_read(uint64_t lack, uint64_t wr_frame, uint64_t f) { return lack && wr_frame == lack && f > lack + 1; }
// The shapes (width, height, format) such a read was found on: a new target of one waits for its pipelines from then on, as without the switch. VKPG_KEPT shapes
// at most: one more ends the rule for every shape (all)
enum { VKPG_KEPT = 16 };
typedef struct { uint32_t n, all; struct { uint32_t w, h, fmt; } s[VKPG_KEPT]; } vkpg_kept;
static inline int vkpg_kept_has(const vkpg_kept *k, uint32_t w, uint32_t h, uint32_t fmt) {
    if (k->all) return 1;
    for (uint32_t i = 0; i < k->n; i++) if (k->s[i].w == w && k->s[i].h == h && k->s[i].fmt == fmt) return 1;
    return 0;
}
static inline int vkpg_kept_add(vkpg_kept *k, uint32_t w, uint32_t h, uint32_t fmt) {   // 1: added (or the set was full: all), 0: known already
    if (vkpg_kept_has(k, w, h, fmt)) return 0;
    if (k->n >= VKPG_KEPT) { k->all = 1; return 1; }
    k->s[k->n].w = w; k->s[k->n].h = h; k->s[k->n].fmt = fmt; k->n++;
    return 1;
}
// What became of the targets whose passes waited, or left draws out in their first frame (a measurement: no decision reads it).
enum { VKPG_NT = 64, VKPG_NT_AGE = 600, VKPG_NT_AGAIN = 0, VKPG_NT_LATER = 1, VKPG_NT_KEPT = 2, VKPG_NT_FORGOT = 3 };
// pipes: pipelines made on the frame path in the pass; skips: draws left out in it (let: the pass was one that may leave draws out, vkpg_new_target_skips)
typedef struct { uintptr_t key; uint64_t f0; uint32_t pipes, skips, w, h, fmt, layers; uint8_t open, cls, let; } vkpg_nt_ent;   // cls: VKPG_T_NEW or VKPG_T_GAP
typedef struct { vkpg_nt_ent e[VKPG_NT]; int open; uint64_t targets[3], pipes[3], out_t[3][4], out_p[3][4], out_s[3][4]; } vkpg_nt;   // ([cls]; out_*: [cls][outcome])
static inline void vkpg_nt_close(vkpg_nt *t, vkpg_nt_ent *e, int outcome) {
    t->out_t[e->cls][outcome]++; t->out_p[e->cls][outcome] += e->pipes; if (e->let) t->out_s[e->cls][outcome] += e->skips;
    e->open = 0; t->open--;
}
static inline int vkpg_nt_first(vkpg_nt *t, uintptr_t key, uint64_t f, int cls, int let, uint32_t w, uint32_t h, uint32_t fmt, uint32_t layers) {
    int i, idle = -1, old = 0;
    for (i = 0; i < VKPG_NT; i++) {
        const vkpg_nt_ent *e = &t->e[i];
        if (e->open && e->key == key && e->f0 == f) return i;
        if (!e->open) { if (idle < 0 || t->e[idle].open) idle = i; continue; }
        if (!e->pipes && !(e->let && e->skips) && (idle < 0 || (t->e[idle].open && e->f0 < t->e[idle].f0))) idle = i;
        if (e->f0 < t->e[old].f0 || !t->e[old].open) old = i;
    }
    i = idle >= 0 ? idle : old;
    if (t->e[i].open) vkpg_nt_close(t, &t->e[i], VKPG_NT_FORGOT);
    t->e[i] = (vkpg_nt_ent){ .key = key, .f0 = f, .w = w, .h = h, .fmt = fmt, .layers = layers, .open = 1, .cls = (uint8_t)cls, .let = (uint8_t)(let != 0) };
    t->open++; t->targets[cls]++;
    return i;
}
static inline void vkpg_nt_add(vkpg_nt *t, int i, uintptr_t key, uint32_t n, uint32_t s) {
    if (i < 0 || i >= VKPG_NT || !t->e[i].open || t->e[i].key != key) return;
    t->e[i].pipes += n; t->pipes[t->e[i].cls] += n; t->e[i].skips += s;
}
static inline int64_t vkpg_nt_again(vkpg_nt *t, uintptr_t key, uint64_t prev, uint64_t f, vkpg_nt_ent *out) {
    if (!t->open) return -1;
    for (int i = 0; i < VKPG_NT; i++) {
        vkpg_nt_ent *e = &t->e[i];
        if (!e->open || e->key != key || e->f0 >= f) continue;
        uint64_t gap = (prev > e->f0 ? prev : f) - e->f0;
        if (out) *out = *e;
        vkpg_nt_close(t, e, gap <= 2 ? VKPG_NT_AGAIN : VKPG_NT_LATER);
        return (int64_t)gap;
    }
    return -1;
}
static inline int vkpg_nt_age(vkpg_nt *t, uint64_t f, vkpg_nt_ent *out) {
    if (!t->open) return 0;
    for (int i = 0; i < VKPG_NT; i++) {
        vkpg_nt_ent *e = &t->e[i];
        if (!e->open || f < e->f0 || f - e->f0 <= VKPG_NT_AGE) continue;
        if (out) *out = *e;
        vkpg_nt_close(t, e, VKPG_NT_KEPT);
        return 1;
    }
    return 0;
}

// Whether a bounded wait is not worth starting: the pipeline's shader is known to compile long (.heavy: it took heavy_ms, DM_VK_PREWARM_HEAVY_MS, or more before)
// and the wait is shorter than that, so it would end with the pipeline not made and the frame wait_ms later. heavy_ms 0: no shader is counted as long
static inline int vkpg_wait_futile(int heavy, int wait_ms, int heavy_ms) { return heavy && heavy_ms > 0 && wait_ms > 0 && wait_ms < heavy_ms; }

// The pipeline cache blob last read or written (its size, this device's vendorID, deviceID and pipelineCacheUUID from VkPhysicalDeviceProperties, and a 64-bit hash of
// the whole VK_SUCCESS blob), so a save whose blob matches it (a fingerprint match, not a byte comparison) is skipped.
typedef struct {
    size_t size;
    uint32_t vendor, device;
    uint8_t uuid[16];
    uint64_t hash;
    int valid;
} vkpg_pcache_stamp;

// A 64-bit hash of len bytes for the skip above: XXH64 (seed 0), written here from its published specification.
static inline uint64_t vkpg_rd64_(const uint8_t *p) {
    return (uint64_t)p[0] | (uint64_t)p[1] << 8 | (uint64_t)p[2] << 16 | (uint64_t)p[3] << 24 | (uint64_t)p[4] << 32 | (uint64_t)p[5] << 40 | (uint64_t)p[6] << 48 | (uint64_t)p[7] << 56;
}
#define VKPG_XP1 0x9E3779B185EBCA87ull
#define VKPG_XP2 0xC2B2AE3D27D4EB4Full
#define VKPG_XP3 0x165667B19E3779F9ull
#define VKPG_XP4 0x85EBCA77C2B2AE63ull
#define VKPG_XP5 0x27D4EB2F165667C5ull
static inline uint64_t vkpg_rotl64_(uint64_t x, int r) { return (x << r) | (x >> (64 - r)); }
static inline uint64_t vkpg_xround_(uint64_t acc, uint64_t in) { acc += in * VKPG_XP2; acc = vkpg_rotl64_(acc, 31); return acc * VKPG_XP1; }
static inline uint64_t vkpg_xmerge_(uint64_t acc, uint64_t v) { acc ^= vkpg_xround_(0, v); return acc * VKPG_XP1 + VKPG_XP4; }
static inline uint64_t vkpg_hash64(const void *data, size_t len) {
    const uint8_t *p = (const uint8_t *)data;
    size_t left = len;
    uint64_t h;
    if (left >= 32) {
        uint64_t v1 = VKPG_XP1 + VKPG_XP2, v2 = VKPG_XP2, v3 = 0, v4 = 0 - VKPG_XP1;
        do {
            v1 = vkpg_xround_(v1, vkpg_rd64_(p)); v2 = vkpg_xround_(v2, vkpg_rd64_(p + 8));
            v3 = vkpg_xround_(v3, vkpg_rd64_(p + 16)); v4 = vkpg_xround_(v4, vkpg_rd64_(p + 24));
            p += 32; left -= 32;
        } while (left >= 32);
        h = vkpg_rotl64_(v1, 1) + vkpg_rotl64_(v2, 7) + vkpg_rotl64_(v3, 12) + vkpg_rotl64_(v4, 18);
        h = vkpg_xmerge_(h, v1); h = vkpg_xmerge_(h, v2); h = vkpg_xmerge_(h, v3); h = vkpg_xmerge_(h, v4);
    } else h = VKPG_XP5;
    h += (uint64_t)len;
    for (; left >= 8; p += 8, left -= 8) { h ^= vkpg_xround_(0, vkpg_rd64_(p)); h = vkpg_rotl64_(h, 27) * VKPG_XP1 + VKPG_XP4; }
    if (left >= 4) {
        uint64_t w = (uint64_t)p[0] | (uint64_t)p[1] << 8 | (uint64_t)p[2] << 16 | (uint64_t)p[3] << 24;
        h ^= w * VKPG_XP1; h = vkpg_rotl64_(h, 23) * VKPG_XP2 + VKPG_XP3; p += 4; left -= 4;
    }
    for (; left > 0; p++, left--) { h ^= (uint64_t)*p * VKPG_XP5; h = vkpg_rotl64_(h, 11) * VKPG_XP1; }
    h ^= h >> 33; h *= VKPG_XP2; h ^= h >> 29; h *= VKPG_XP3; h ^= h >> 32;
    return h;
}

static inline uint32_t vkpg_rd32_(const uint8_t *p) { return (uint32_t)p[0] | (uint32_t)p[1] << 8 | (uint32_t)p[2] << 16 | (uint32_t)p[3] << 24; }
// The pipeline cache header (VkPipelineCacheHeaderVersionOne: headerSize 32, version VK_PIPELINE_CACHE_HEADER_VERSION_ONE, vendorID, deviceID, pipelineCacheUUID; read
// little-endian) of the device given: 1 when data is such a cache
static inline int vkpg_pcache_header_ok(const void *data, size_t n, uint32_t vendor, uint32_t device, const uint8_t uuid[16]) {
    if (!data || n < 32 || !uuid) return 0;
    const uint8_t *p = (const uint8_t *)data;
    uint32_t hl = vkpg_rd32_(p), ver = vkpg_rd32_(p + 4), ven = vkpg_rd32_(p + 8), dev = vkpg_rd32_(p + 12);
    return hl == 32 && ver == 1 && ven == vendor && dev == device && !memcmp(p + 16, uuid, 16);
}

static inline int vkpg_pcache_unchanged(const vkpg_pcache_stamp *last, size_t cur_size, uint32_t vendor, uint32_t device, const uint8_t cur_uuid[16], uint64_t cur_hash) {
    if (!last || !last->valid || !cur_size || !cur_uuid) return 0;
    return last->size == cur_size && last->hash == cur_hash && last->vendor == vendor && last->device == device && memcmp(last->uuid, cur_uuid, 16) == 0;
}

static inline void vkpg_pcache_mark(vkpg_pcache_stamp *last, size_t size, uint32_t vendor, uint32_t device, const uint8_t uuid[16], uint64_t hash) {
    if (!last || !uuid) return;
    last->size = size;
    last->vendor = vendor; last->device = device;
    memcpy(last->uuid, uuid, 16);
    last->hash = hash;
    last->valid = size > 0;
}

// The cache file's stamp <file>.lib (vka_pckeep.h) as last known on disk: its hash (valid 0: none, or not known).
typedef struct { uint64_t hash; int valid; } vkpg_lib_stamp;

static inline void vkpg_lib_known(vkpg_lib_stamp *s, const void *txt, size_t len) {
    if (!s) return;
    s->valid = txt != NULL; s->hash = txt ? vkpg_hash64(txt, len) : 0;
}

// Forward declaration: the atomic writer below
static inline int vkpg_write_atomic(const char *path, const char *tmp, const void *data, size_t len);

// The stamp text txt (len bytes) to path through tmp unless it is the one already there: 1 written, 0 already there, -1 not written (its removal attempted).
static inline int vkpg_lib_sync(vkpg_lib_stamp *s, const char *path, const char *tmp, const void *txt, size_t len) {
    if (!s || !path || !tmp) return -1;
    if (!txt) { vkpg_unlink_(path); s->valid = 0; s->hash = 0; return -1; }
    uint64_t h = vkpg_hash64(txt, len);
    if (s->valid && s->hash == h) return 0;
    if (vkpg_write_atomic(path, tmp, txt, len)) { s->valid = 1; s->hash = h; return 1; }
    vkpg_unlink_(path); s->valid = 0; s->hash = 0;
    return -1;
}

// Replace path with len bytes through tmp and rename (1 on success; tmp removed on failure, the file path held before kept).
static inline int vkpg_write_atomic(const char *path, const char *tmp, const void *data, size_t len) {
    FILE *f = (path && tmp && data) ? fopen(tmp, "wb") : NULL;
    if (f) {
        int ok = len == 0 || fwrite(data, 1, len, f) == len;
        if (fclose(f)) ok = 0;
#ifdef _WIN32
        if (ok) { vkpg_unlink_(path); if (!rename(tmp, path)) return 1; }
#else
        if (ok && !rename(tmp, path)) return 1;
#endif
    }
    if (tmp) vkpg_unlink_(tmp);
    return 0;
}
#endif
