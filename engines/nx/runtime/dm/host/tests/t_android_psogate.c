// The background pipeline compiles' gate (dm/gfx/vk_android/vka_psogate.h; vka_pso.c gate_enter / gate_leave): how many compiles memory and the memory maps allow at
// once, the frame's compiles before the speculative ones (prewarm, optimizer), a known long compile alone, and a simulated market backlog (Ocarina of Time,
// Castle Town, Turnip on the Adreno 840) under the gate against the one-at-a-time mutex it replaced
#include <stdio.h>
#include <stdlib.h>
#include <sys/stat.h>
#ifdef _WIN32
#include <direct.h>
#define F_OK 0
#define t_access _access
#define t_unlink _unlink
#define t_rmdir _rmdir
#define t_mkdir(p) _mkdir(p)
#else
#define t_access access
#define t_unlink unlink
#define t_rmdir rmdir
#define t_mkdir(p) mkdir((p), 0700)
#endif
#include "../../gfx/vk_android/vka_psogate.h"

static int fails;
#define CHECK(c, ...) do { if (!(c)) { fails++; printf("FAIL %s:%d: ", __FILE__, __LINE__); printf(__VA_ARGS__); printf("\n"); } } while (0)

// A toy scheduler over the gate: jobs arrive (frame or speculative, a cost in ticks), each tick admits waiters in order (frame ones first in the queue the threads
// would form; the gate decides), running jobs advance one tick. Returns the tick the last frame job finished
typedef struct { int frame, heavy, cost, left, state; } job;   // state 0 waiting, 1 running, 2 done
static int run(job *j, int n, int slots, int threads_frame, int threads_spec, int *max_busy, int *spec_before_frame) {
    vkpg_state s = {0}; int t = 0, last_frame = 0; *max_busy = 0; *spec_before_frame = 0;
    for (int i = 0; i < n; i++) { j[i].left = j[i].cost; j[i].state = 0; }
    for (t = 0; t < 100000; t++) {
        // waiting counts: the oldest threads_frame frame jobs and threads_spec speculative jobs are what the threads hold
        int fw = 0, fhw = 0, sw = 0, shw = 0, cf = 0, cs = 0;
        for (int i = 0; i < n; i++) if (!j[i].state) {
            if (j[i].frame && cf < threads_frame) { cf++; if (j[i].heavy) fhw++; else fw++; }
            if (!j[i].frame && cs < threads_spec) { cs++; if (j[i].heavy) shw++; else sw++; }
        }
        s.frame_wait = fw; s.frame_heavy_wait = fhw; s.spec_wait = sw; s.spec_heavy_wait = shw;
        cf = cs = 0;
        for (int i = 0; i < n; i++) {
            if (j[i].state) continue;
            int mine = j[i].frame ? cf++ < threads_frame : cs++ < threads_spec;
            if (!mine) continue;
            // the asking thread is not counted among the waiters
            vkpg_state o = s;
            if (j[i].frame) { if (j[i].heavy) o.frame_heavy_wait--; else o.frame_wait--; } else { if (j[i].heavy) o.spec_heavy_wait--; else o.spec_wait--; }
            if (vkpg_may_enter(&o, slots, j[i].frame, j[i].heavy)) {
                if (!j[i].frame && o.frame_wait + o.frame_heavy_wait > 0) (*spec_before_frame)++;   // (a speculative start while a frame compile waited)
                j[i].state = 1; s.busy++; s.heavy_busy += j[i].heavy;
                if (j[i].frame) { if (j[i].heavy) s.frame_heavy_wait--; else s.frame_wait--; } else { if (j[i].heavy) s.spec_heavy_wait--; else s.spec_wait--; }
            }
        }
        if (s.busy > *max_busy) *max_busy = s.busy;
        int done = 1;
        for (int i = 0; i < n; i++) {
            if (j[i].state == 1 && --j[i].left <= 0) { j[i].state = 2; s.busy--; s.heavy_busy -= j[i].heavy; if (j[i].frame) last_frame = t + 1; }
            if (j[i].state != 2) done = 0;
        }
        if (done) break;
    }
    return last_frame;
}

// The asynchronous queue on one compile at a time (Turnip's default): jobs of a cost in ticks arrive at their tick, one runs at a time; ordered = least cost first with the
// oldest in turn (vkpg_take_oldest; fair = ticks), else arrival order. Fills done[] with each job's finishing tick; returns the tick the last one finished
typedef struct { int arrive, cost, done; } qjob;
static int qrun(qjob *j, int n, int ordered, int fair, int *n_oldest) {
    int t = 0, left = n; long credit = 0; *n_oldest = 0;
    for (int i = 0; i < n; i++) j[i].done = -1;
    while (left) {
        int head = -1, best = -1;   // head: the oldest queued (arrival, then index); best: the least cost (first among equals)
        for (int i = 0; i < n; i++) if (j[i].done < 0 && j[i].arrive <= t) {
            if (head < 0 || j[i].arrive < j[head].arrive) head = i;
            if (best < 0 || j[i].cost < j[best].cost || (j[i].cost == j[best].cost && j[i].arrive < j[best].arrive)) best = i;
        }
        if (head < 0) { t++; continue; }
        int pick = head, old = 1;
        if (ordered && !vkpg_take_oldest((uint64_t)(t - j[head].arrive), (uint64_t)fair, credit)) { pick = best; old = pick == head; }
        t += j[pick].cost; j[pick].done = t; left--;
        if (old) { credit -= j[pick].cost; (*n_oldest)++; } else credit += j[pick].cost;
        if (credit > fair) credit = fair;
    }
    return t;
}
typedef struct { int arrive, cost, heavy, start, done, state; long pred; } ajob;
static int arun(ajob *j, int n, int threads, int slots, int fair, int prepop, int *alone) {
    vkpg_state g = {0}; long credit = 0; int t, left = n, held[8], reg[8], run[8], old[8], dues[8]; *alone = 1;
    for (int i = 0; i < n; i++) { j[i].start = j[i].done = -1; j[i].state = 0; j[i].pred = j[i].heavy ? 1000000 + j[i].cost : j[i].cost; }
    for (int k = 0; k < threads; k++) { held[k] = run[k] = -1; reg[k] = 0; }
    for (t = 0; left && t < 1000000; t++) {
        for (int k = 0; k < threads; k++) if (run[k] >= 0 && j[run[k]].done == t) { g.busy--; g.heavy_busy -= j[run[k]].heavy; run[k] = -1; }
        for (int k = 0; k < threads; k++) {
            if (run[k] >= 0) continue;
            if (reg[k] == 1) g.frame_wait--; else if (reg[k] == 2) g.frame_heavy_wait--;
            reg[k] = 0;
            int pick = held[k], due = held[k] >= 0 ? dues[k] : 1;
            if (pick < 0) {
                int head = -1, best = -1;
                for (int i = 0; i < n; i++) if (!j[i].state && j[i].arrive <= t) {
                    if (head < 0 || j[i].arrive < j[head].arrive) head = i;
                    if (best < 0 || j[i].pred < j[best].pred) best = i;
                }
                if (head < 0) continue;
                pick = head;
                if (!vkpg_take_oldest((uint64_t)(t - j[head].arrive), (uint64_t)fair, credit)) { pick = best; due = 0; }
                old[k] = pick == head; dues[k] = due;
                if (prepop) { held[k] = pick; j[pick].state = 1; }
            }
            int h = j[pick].heavy, act = prepop ? (vkpg_may_enter(&g, slots, 1, h) ? VKPG_AS_TAKE : h ? VKPG_AS_DRAIN : VKPG_AS_WAIT) : vkpg_as_pick(&g, slots, h, due);
            if (act == VKPG_AS_TAKE) {
                if (h && g.busy) *alone = 0;
                if (!h && g.heavy_busy) *alone = 0;
                g.busy++; g.heavy_busy += h; j[pick].state = 2; j[pick].start = t; j[pick].done = t + j[pick].cost; run[k] = pick; held[k] = -1; left--;
                if (old[k]) credit -= j[pick].cost; else credit += j[pick].cost;
                if (credit > fair) credit = fair;
            } else { reg[k] = act == VKPG_AS_DRAIN ? 2 : 1; if (reg[k] == 1) g.frame_wait++; else g.frame_heavy_wait++; }
        }
    }
    int last = 0; for (int i = 0; i < n; i++) if (j[i].done > last) last = j[i].done;
    return last;
}
static int qnth(const qjob *j, int n, int pct) {   // the tick by which pct % of the jobs were done
    static int d[4096]; for (int i = 0; i < n; i++) d[i] = j[i].done;
    for (int i = 1; i < n; i++) for (int k = i; k > 0 && d[k - 1] > d[k]; k--) { int x = d[k]; d[k] = d[k - 1]; d[k - 1] = x; }
    return d[(n * pct + 99) / 100 - 1];
}

int main(void) {
    // Speculative compiles hold from half the memory maps' limit (the frame's never: the caller does not ask); unknown counts hold nothing
    CHECK(vkpg_spec_ok(11645, 65530, 50) && vkpg_spec_ok(32764, 65530, 50), "speculative compiles start under half of the limit (a compile adds up to 28,000 maps: 43 %%)");
    CHECK(!vkpg_spec_ok(32765, 65530, 50) && !vkpg_spec_ok(57807, 65530, 50) && !vkpg_spec_ok(66276, 65530, 50) && !vkpg_spec_ok(11645, 65530, 10), "and not from half of it on (#338 ran prewarm on at 57,807 and 64,529)");
    CHECK(vkpg_spec_ok(-1, 65530, 50) && vkpg_spec_ok(60000, 0, 50) && vkpg_spec_ok(60000, -1, 50) && vkpg_spec_ok(60000, 65530, 0), "an unknown count or limit holds nothing");
    // The default cap by driver
    CHECK(vkpg_cap_default(1) == 1 && vkpg_cap_default(0) == VKPG_CAP, "one compile at a time on Turnip, the cap elsewhere");
    CHECK(vkpg_slots(6430, 10616, 65530, vkpg_cap_default(1)) == 1, "Turnip with memory and maps to spare: still one");
    CHECK(!vkpg_take_oldest(1999, 2000, 0) && vkpg_take_oldest(2000, 2000, 0) && !vkpg_take_oldest(5000, 2000, -1), "the oldest's turn: waited long enough and the cheap ones had their time");

    // Ocarina of Time's Castle Town market on Turnip, cold (run2-tu, 2026-11-11), in ticks of 10 ms: 552 pipelines queued within a few seconds, 58 of their libraries slow
    // (pixel shaders of 99-130 KB, ~1.9 s each: 120 of the 125 s of library time), the ~210 others ~5 s in all; one compile at a time. In arrival order a slow one came
    // every ~10 jobs, so most of the cheap ones waited behind them
    {
        enum { NQ = 552 }; static qjob Q[NQ]; int no;
        for (int i = 0; i < NQ; i++) Q[i] = (qjob){i / 2, i % 10 == 4 ? 190 : 1, 0};   // (arriving over ~2.8 s, a slow one every 10th: 55)
        int fifo_end = qrun(Q, NQ, 0, 200, &no), fifo90 = qnth(Q, NQ, 90), fifo50 = qnth(Q, NQ, 50);
        int ord_end = qrun(Q, NQ, 1, 200, &no), ord90 = qnth(Q, NQ, 90), ord50 = qnth(Q, NQ, 50);
        int slow_max = 0; for (int i = 0; i < NQ; i++) if (Q[i].cost > 1 && Q[i].done > slow_max) slow_max = Q[i].done;
        CHECK(ord_end == fifo_end, "the same work either way: done at the same tick (%d against %d)", ord_end, fifo_end);
        CHECK(ord50 * 5 < fifo50, "half the pipelines made 5 times sooner (8.5 here) (tick %d against %d)", ord50, fifo50);
        CHECK(ord90 * 5 < fifo90, "90 %% of them 5 times sooner (9.3 here) (tick %d against %d)", ord90, fifo90);
        CHECK(no > 0 && slow_max <= fifo_end, "the slow ones took their turns and all were made (%d oldest picks, last at %d)", no, slow_max);
    }
    // Cheap pipelines that never stop coming (one a tick, each one tick) do not starve a slow one: it waits about the fair time, not for ever
    {
        enum { NQ = 2001 }; static qjob Q[NQ]; int no;
        Q[0] = (qjob){0, 190, 0}; for (int i = 1; i < NQ; i++) Q[i] = (qjob){i - 1, 1, 0};
        qrun(Q, NQ, 1, 200, &no);
        CHECK(Q[0].done > 0 && Q[0].done <= 200 + 190 + 1, "the slow one made after its fair wait (tick %d)", Q[0].done);
        int late = 0; for (int i = 1; i < NQ; i++) if (Q[i].done - Q[i].arrive > 190 + 200 + 2) late++;
        CHECK(!late, "no cheap one waited more than one slow compile and the fair time (%d did)", late);
    }

    // Slots by memory and maps
    CHECK(vkpg_slots(0, -1, 0, 4) == 4, "nothing known: the cap");
    CHECK(vkpg_slots(1700, -1, 0, 4) == 1, "the market's 1.7 GB available: one at a time");
    CHECK(vkpg_slots(2048, -1, 0, 4) == 1, "at the free share: one");
    CHECK(vkpg_slots(2048 + 512, -1, 0, 4) == 2, "512 MiB more: two");
    CHECK(vkpg_slots(6430, -1, 0, 4) == 4, "a fresh start (6.4 GB): the cap");
    CHECK(vkpg_slots(6430, -1, 0, 2) == 2, "DM_VK_PSO_SLOTS=2");
    CHECK(vkpg_slots(6430, -1, 0, 0) == 1 && vkpg_slots(6430, -1, 0, -3) == 1, "a cap under 1: one");
    CHECK(vkpg_slots(64000, -1, 0, 99) == VKPG_CAP_MAX, "the cap's own limit");
    CHECK(vkpg_slots(6430, 10616, 65530, 4) == 4, "16 %% of the maps: room for the cap (got %d)", vkpg_slots(6430, 10616, 65530, 4));
    CHECK(vkpg_slots(6430, 33600, 65530, 4) == 2, "the market's 33,600 of 65,530 maps: 15,500 to the budget, two (got %d)", vkpg_slots(6430, 33600, 65530, 4));
    CHECK(vkpg_slots(6430, 49200, 65530, 4) == 1, "past the budget (75 %%): one");
    CHECK(vkpg_slots(6430, 65530, 65530, 4) == 1, "at the limit: still one (the frame's pipelines must be made)");
    for (long m = 0; m < 65530; m += 101) CHECK(vkpg_slots(6430, m + 101, 65530, 4) <= vkpg_slots(6430, m, 65530, 4), "never more as the maps climb (%ld)", m);
    for (uint64_t a = 1; a < 8000; a += 37) CHECK(vkpg_slots(a + 37, -1, 0, 4) >= vkpg_slots(a, -1, 0, 4), "never fewer as memory frees (%llu)", (unsigned long long)a);

    // Admission
    vkpg_state s = {0};
    CHECK(vkpg_may_enter(&s, 1, 1, 0) && vkpg_may_enter(&s, 1, 0, 0), "an idle gate admits either kind");
    s.busy = 1;
    CHECK(!vkpg_may_enter(&s, 1, 1, 0), "one slot taken: the frame's waits");
    CHECK(vkpg_may_enter(&s, 2, 1, 0) && vkpg_may_enter(&s, 2, 0, 0), "a second slot: either");
    s.frame_wait = 1;
    CHECK(vkpg_may_enter(&s, 2, 1, 0) && !vkpg_may_enter(&s, 2, 0, 0), "a frame compile waiting: no speculative one starts, another frame one does");
    s = (vkpg_state){.busy = 1, .heavy_busy = 1};
    CHECK(!vkpg_may_enter(&s, 4, 1, 0) && !vkpg_may_enter(&s, 4, 1, 1), "a long one runs alone");
    s = (vkpg_state){.busy = 1};
    CHECK(!vkpg_may_enter(&s, 4, 1, 1), "a long one waits for the others to finish");
    s = (vkpg_state){.busy = 0};
    CHECK(vkpg_may_enter(&s, 4, 1, 1) && vkpg_may_enter(&s, 4, 0, 1), "and starts on an idle gate");
    s = (vkpg_state){.busy = 1, .frame_heavy_wait = 1};
    CHECK(!vkpg_may_enter(&s, 4, 1, 0) && !vkpg_may_enter(&s, 4, 0, 0), "the frame's long one waiting: the gate drains for it");
    s = (vkpg_state){.busy = 1, .spec_heavy_wait = 1};
    CHECK(vkpg_may_enter(&s, 4, 1, 0) && !vkpg_may_enter(&s, 4, 0, 0), "a speculative long one waiting: frame compiles go on, speculative ones drain");
    s = (vkpg_state){.busy = 0, .frame_wait = 1};
    CHECK(!vkpg_may_enter(&s, 4, 0, 1), "a speculative long one does not start while the frame's wait");

    // The market: 2 asynchronous threads with 300 frame jobs (5 ticks each, some long), 4 prewarm threads with 700 speculative jobs, arriving at once.
    enum { NF = 300, NS = 700 };
    static job J[NF + NS]; int mb, sbf;
    for (int i = 0; i < NS; i++) J[i] = (job){0, i % 50 == 7, 5, 0, 0};          // the prewarm list, queued first (it starts at the title screen)
    for (int i = 0; i < NF; i++) J[NS + i] = (job){1, i % 60 == 3, 5, 0, 0};     // the market's misses
    int one = run(J, NF + NS, 1, 2, 4, &mb, &sbf);
    CHECK(mb == 1, "one slot: never two at once (%d)", mb);
    CHECK(sbf == 0, "one slot: no speculative compile starts while frame ones wait (%d did)", sbf);
    CHECK(one <= NF * 5 + 5, "one slot: the frame's backlog drains in its own compile time, not behind the prewarm list (tick %d)", one);
    int two = run(J, NF + NS, 2, 2, 4, &mb, &sbf);
    CHECK(mb <= 2 && sbf == 0, "two slots: at most two, frame first (max %d, speculative early %d)", mb, sbf);
    CHECK(two < one * 3 / 4, "two slots drain the frame's backlog faster (%d against %d)", two, one);
    // The mutex it replaced, modelled as one slot taken in arrival order whatever the kind: the frame's backlog waited for the prewarm list
    int fifo_last = (NS + NF) * 5;   // every job before the last frame one ran first, one at a time
    CHECK(one < fifo_last / 2, "frame first beats arrival order by more than half (%d against %d)", one, fifo_last);

    // Pipeline cache save skip (size + vendor/device/UUID + whole-blob hash) and atomic write
    vkpg_pcache_stamp st = {0};
    const uint8_t uuid_a[16] = {1,2,3,4,5,6,7,8,9,10,11,12,13,14,15,16};
    const uint8_t uuid_b[16] = {1,2,3,4,5,6,7,8,9,10,11,12,13,14,15,99};
    const uint32_t VEN = 0x5143, DEV = 0x44050001;
    uint8_t blob[1024]; for (int i = 0; i < 1024; i++) blob[i] = (uint8_t)(i * 7);
    uint64_t h1 = vkpg_hash64(blob, sizeof blob);
    CHECK(!vkpg_pcache_unchanged(&st, 1024, VEN, DEV, uuid_a, h1), "invalid stamp never skips");
    vkpg_pcache_mark(&st, 1024, VEN, DEV, uuid_a, h1);
    CHECK(vkpg_pcache_unchanged(&st, 1024, VEN, DEV, uuid_a, h1), "same blob, size and device skips save");
    blob[517] ^= 1; uint64_t h2 = vkpg_hash64(blob, sizeof blob);
    CHECK(h2 != h1, "one changed byte changes the hash");
    CHECK(!vkpg_pcache_unchanged(&st, 1024, VEN, DEV, uuid_a, h2), "equal size, changed content triggers save");
    CHECK(!vkpg_pcache_unchanged(&st, 2048, VEN, DEV, uuid_a, h1), "changed size triggers save");
    CHECK(!vkpg_pcache_unchanged(&st, 1024, VEN, DEV, uuid_b, h1), "changed UUID triggers save");
    CHECK(!vkpg_pcache_unchanged(&st, 1024, VEN + 1, DEV, uuid_a, h1), "changed vendorID triggers save");
    CHECK(!vkpg_pcache_unchanged(&st, 1024, VEN, DEV + 1, uuid_a, h1), "changed deviceID triggers save");
    CHECK(!vkpg_pcache_unchanged(&st, 0, VEN, DEV, uuid_a, h1), "zero size never skips");
    blob[517] ^= 1;

    {
        uint8_t seq[100]; for (int i = 0; i < 100; i++) seq[i] = (uint8_t)i;
        CHECK(vkpg_hash64("", 0) == 0xef46db3751d8e999ull && vkpg_hash64("abc", 3) == 0x44bc2cf5ad770999ull, "XXH64 reference vectors (empty, abc)");
        CHECK(vkpg_hash64(seq, 100) == 0x6ac1e58032166597ull && vkpg_hash64(seq, 7) == 0x14cc643f630c72d2ull && vkpg_hash64(seq, 36) == 0xdde0ef85e3aef05cull,
              "XXH64 reference vectors (0..99 at lengths 100, 7, 36)");
        uint8_t hdr[48] = {0}; uint32_t hl = 32, ver = 1;
        memcpy(hdr, &hl, 4); memcpy(hdr + 4, &ver, 4); memcpy(hdr + 8, &VEN, 4); memcpy(hdr + 12, &DEV, 4); memcpy(hdr + 16, uuid_a, 16);
        CHECK(vkpg_pcache_header_ok(hdr, sizeof hdr, VEN, DEV, uuid_a), "header of this device");
        CHECK(!vkpg_pcache_header_ok(hdr, sizeof hdr, VEN + 1, DEV, uuid_a), "header of another vendor");
        CHECK(!vkpg_pcache_header_ok(hdr, sizeof hdr, VEN, DEV + 1, uuid_a), "header of another device");
        CHECK(!vkpg_pcache_header_ok(hdr, sizeof hdr, VEN, DEV, uuid_b), "header of another UUID");
        CHECK(!vkpg_pcache_header_ok(hdr, 31, VEN, DEV, uuid_a), "short header");
    }

    char dir[256];
#ifdef _WIN32
    const char *td = getenv("TEMP"); if (!td) td = ".";
    snprintf(dir, sizeof dir, "%s\\t_pcache_test", td);
    t_mkdir(dir);
#else
    snprintf(dir, sizeof dir, "/tmp/t_pcache_XXXXXX");
    CHECK(mkdtemp(dir) != NULL, "mkdtemp");
#endif
    char path[320], tmp[320];
    snprintf(path, sizeof path, "%s/cache.bin", dir);
    snprintf(tmp, sizeof tmp, "%s/cache.bin.tmp", dir);
    const char *v1 = "hello-v1";
    CHECK(vkpg_write_atomic(path, tmp, v1, strlen(v1)), "atomic write v1 succeeds");
    CHECK(t_access(tmp, F_OK) != 0, "tmp removed after rename");
    FILE *rf = fopen(path, "rb");
    char rbuf[32] = {0};
    CHECK(rf && fread(rbuf, 1, sizeof rbuf, rf) == strlen(v1) && strcmp(rbuf, v1) == 0, "v1 contents match");
    if (rf) fclose(rf);
    CHECK(!vkpg_write_atomic(path, tmp, NULL, 10), "atomic write with NULL data fails");
    CHECK(t_access(tmp, F_OK) != 0, "tmp absent after failed write");
    {
        char lp[320], lt[320]; snprintf(lp, sizeof lp, "%s/cache.bin.lib", dir); snprintf(lt, sizeof lt, "%s/cache.bin.lib.tmp", dir);
        vkpg_lib_stamp ls = {0};
        vkpg_lib_known(&ls, NULL, 0);
        const char *t1 = "00000000000000aa\nkeep 1 dead 0 shaders 1\n0000000000000001 0000000000000011\n";
        CHECK(vkpg_lib_sync(&ls, lp, lt, t1, strlen(t1)) == 1, "missing stamp written");
        CHECK(vkpg_lib_sync(&ls, lp, lt, t1, strlen(t1)) == 0, "same stamp not rewritten");
        const char *t2 = "00000000000000aa\nkeep 1 dead 0 shaders 2\n0000000000000001 0000000000000011\n0000000000000002 0000000000000022\n";
        CHECK(vkpg_lib_sync(&ls, lp, lt, t2, strlen(t2)) == 1, "updated stamp rewritten");
        CHECK(vkpg_lib_sync(&ls, lp, lt, NULL, 0) == -1 && t_access(lp, F_OK) != 0 && !ls.valid, "NULL removes stamp");
        t_unlink(lp);
    }
    t_unlink(path); t_rmdir(dir);

    // vkpg_target_redrawn, vkpg_as_pick, vkpg_target_class, vkpg_nt, vkpg_with_late, vkpg_new_target_skips, vkpg_wait_futile, vkpg_lack_read, vkpg_kept, vkpg_memu_waits
    CHECK(vkpg_target_redrawn(1, 0, 100, 99, 100) && vkpg_target_redrawn(1, 0, 100, 98, 100), "drawn every frame or every other");
    CHECK(!vkpg_target_redrawn(1, 0, 100, 97, 100) && !vkpg_target_redrawn(1, 0, 100, 0, 100), "old or never drawn");
    CHECK(!vkpg_target_redrawn(0, 0, 99, 98, 100) && !vkpg_target_redrawn(1, 1, 99, 98, 100), "no image or shadow: wait");
    {
        vkpg_state idle = {0}, one = {.busy = 1}, full = {.busy = 4}, hb = {.busy = 1, .heavy_busy = 1}, dr = {.busy = 1, .frame_heavy_wait = 1}, fw = {.busy = 1, .frame_wait = 3};
        CHECK(vkpg_as_pick(&idle, 4, 0, 0) == VKPG_AS_TAKE && vkpg_as_pick(&one, 4, 0, 1) == VKPG_AS_TAKE && vkpg_as_pick(&fw, 4, 0, 0) == VKPG_AS_TAKE, "slot free: taken");
        CHECK(vkpg_as_pick(&full, 4, 0, 0) == VKPG_AS_WAIT && vkpg_as_pick(&one, 1, 0, 1) == VKPG_AS_WAIT, "no slot: stays queued");
        CHECK(vkpg_as_pick(&hb, 4, 0, 0) == VKPG_AS_WAIT && vkpg_as_pick(&dr, 4, 0, 0) == VKPG_AS_WAIT, "heavy busy or draining: stays queued");
        CHECK(vkpg_as_pick(&idle, 4, 1, 0) == VKPG_AS_TAKE && vkpg_as_pick(&one, 4, 1, 0) == VKPG_AS_WAIT && vkpg_as_pick(&one, 4, 1, 1) == VKPG_AS_DRAIN, "heavy pick rules");
    }
    {
        enum { N = 15 }; ajob J[N], K[N]; int alone, alone0;
        J[0] = (ajob){0, 40, 0}; J[1] = (ajob){0, 40, 0}; J[2] = (ajob){1, 100, 1};
        for (int i = 3; i < N; i++) J[i] = (ajob){2 + (i - 3) * 3, 5, 0};
        memcpy(K, J, sizeof J);
        arun(J, N, 4, 4, 2000, 0, &alone); arun(K, N, 4, 4, 2000, 1, &alone0);
        int late = 0, late0 = 0;
        for (int i = 3; i < N; i++) { if (J[i].start > J[i].arrive) late++; if (K[i].start > K[i].arrive) late0++; }
        CHECK(alone && alone0 && !late && late0 == N - 3, "stay-queued avoids heavy stalling cheap burst");
    }
    {
        vkpg_state g = {0}, o = vkpg_with_late(&g, 1);
        CHECK(!vkpg_may_enter(&o, 1, 1, 0) && vkpg_may_enter(&o, 2, 1, 0) && !vkpg_may_enter(&o, 4, 1, 1), "vkpg_with_late holds a slot");
    }
    CHECK(vkpg_new_target_skips(1, VKPG_T_NEW, 1, 1) && !vkpg_new_target_skips(0, VKPG_T_NEW, 1, 1) && !vkpg_new_target_skips(1, VKPG_T_NEW, 6, 1) && !vkpg_new_target_skips(1, VKPG_T_NEW, 1, 32), "vkpg_new_target_skips");
    CHECK(vkpg_wait_futile(1, 200, 1000) && !vkpg_wait_futile(0, 200, 1000) && !vkpg_wait_futile(1, 1000, 1000) && !vkpg_wait_futile(1, 200, 0), "vkpg_wait_futile");
    CHECK(!vkpg_lack_read(0, 100, 105) && !vkpg_lack_read(100, 100, 101) && vkpg_lack_read(100, 100, 102) && !vkpg_lack_read(100, 103, 105), "vkpg_lack_read");
    {
        vkpg_kept k = {0};
        CHECK(vkpg_kept_add(&k, 960, 540, 0x3f) == 1 && vkpg_kept_has(&k, 960, 540, 0x3f) && vkpg_kept_add(&k, 960, 540, 0x3f) == 0, "vkpg_kept");
    }
    CHECK(vkpg_memu_waits(0, 1, 0, 0, 0) == 1 && vkpg_memu_waits(0, 0, 0, 0, 0) == 0 && vkpg_memu_waits(0, 1, 1, 0, 0) == 0 && vkpg_memu_waits(1, 0, 1, 1, 0) == 0, "vkpg_memu_waits");

    if (fails) { printf("t_android_psogate: %d failed\n", fails); return 1; }
    printf("t_android_psogate: ok\n");
    return 0;
}
