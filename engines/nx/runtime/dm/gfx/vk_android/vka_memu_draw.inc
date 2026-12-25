// SPDX-FileCopyrightText: Copyright 2026 Hokkaido contributors (the compute mesh emulation: pavelgajdo/Hokkaido #569)
// SPDX-FileCopyrightText: Copyright 2026 Banana Native (this port)
// SPDX-License-Identifier: GPL-3.0-or-later
//
// Included by vka_draw.c (its bindings and descriptor writes): the compute work of NVN2 task and mesh draws drawn through compute (docs/reference/rendering.md "Mesh draws
// through compute"; vka_memu.c, vka_memu_spv.c). vka_exec.c's look-ahead (memu_scan) finds, when a render pass is about to open, every mesh draw from there to the next
// record that could change what they read or the pass's targets (a dispatch, copy, fill, inline update, barrier, render target change, wait, render condition), and walks
// those records three times with the replay state as it will be at each draw (vka_state_op on a copy):
//   1 (MEMU_ADD) each draw's shaders, compute pipelines and record (its count and first workgroup: the direct draw's, or its indirect record copied on the GPU);
//     then the setup pass: payload and count space for task draws, the mesh output and the dispatch / draw arguments of draws without a task;
//   2 (MEMU_TASK) each task draw's task workgroups (vkCmdDispatchIndirect); then the distribution pass: each task draw's offsets and mesh output;
//   3 (MEMU_MESH) each draw's mesh workgroups;
// with one barrier between the steps (memu_bar), so the pass's whole mesh work costs five barriers (three without a task draw) and no render pass break; Hokkaido ended the pass for each draw. The draws
// then find their record (vka_memu_cur) and draw the arena with the mesh shader's vertex shader: vkCmdDrawIndexedIndirect (indexed triangles) or vkCmdDrawIndirect.
// A mesh draw met inside an open pass that the look-ahead did not reach ends the pass and has the look-ahead run from it (counted: "render passes split"). GPL-3.0-or-later.
// A draw's entry is the next one of its record in walk order, not the first one of its record (vka_memu_order.h: one look-ahead can meet a record more than once)
// The look-ahead also crosses game barriers (DM_VK_MESH_EMU_BAR, vka_exec.c memu_walk): each entry keeps how many it crossed before its draw (bar); the replay counts
// the barriers it meets (vka_memu_bar_met) and drops the entries past one it did not take inside the pass, which a new look-ahead from there then makes again
#include "vka_memu_order.h"
enum { MEMU_MAX = VKA_MEMU_ORDER_MAX };
typedef struct { int ok, pso_wait, rec, indexed, points; vka_shader *vs, *ts, *ms, *tcs, *mcs; vka_layout tl, ml; VkPipeline tp, mp;
                 VkBuffer ib; VkDeviceSize io; } memu_ent;   // (ib, io: an indirect draw's {count, first} in guest memory, copied into its record at MEMU_SETUP)
// rec: the batch's records as the GPU reads and writes them. in: where the replay writes their "in" words: the records' own memory without DM_VK_MEMU_STAGE, else
// g_memu_in, which MEMU_SETUP copies into rec (memu_stage). nth: the batch's number in its command buffer (DM_VK_MEMU_PEEK's log)
static struct { int live, ntask, bars, staged, nth; vka_memu_order o; memu_ent e[MEMU_MAX]; uint16_t bar[MEMU_MAX]; vka_span rec; uint32_t *in, *words; VkDescriptorSet set; VkBuffer arena, ctl; uint32_t cap, bound; } MB;
static uint32_t g_memu_in[MEMU_MAX * VKA_MEMU_REC_WORDS];
static memu_ent *g_memu_cur;
uint64_t vka_memu_n_cross, vka_memu_n_dropped, vka_memu_n_nbar;   // entries made past a game barrier, entries dropped at a barrier not taken in the pass, the batches' own barriers
// A task or mesh shader whose compute may run before draws that came before a game barrier in the pass: it writes no memory (those draws may read what it overwrites)
// and samples no texture or image (one may be what they draw into). Reads of buffers are fine: those draws write none (a draw that writes memory makes the next game
// barrier end the pass, vka_rp_game_barrier, and the entries past it go). 378 of OoT's 495 mesh shaders bind neither
static int memu_hoistable(const vka_shader *s) {
    if (!s || !s->e || !s->b) return 1;
    for (unsigned i = 0; i < s->e->bind_count; i++) switch (s->b[i].kind) {
        case DMSH_VK_KIND_SBUF: case DMSH_VK_KIND_SBUF_UBO: if (s->b[i].flags & DMSH_VK_BF_RW) return 0; break;
        case DMSH_VK_KIND_TEX: case DMSH_VK_KIND_TBUF: case DMSH_VK_KIND_IMG: case DMSH_VK_KIND_TEX_UBO: case DMSH_VK_KIND_TEX_C2A: case DMSH_VK_KIND_TEX_POOL:
        case DMSH_VK_KIND_TBUF_UBO: case DMSH_VK_KIND_GMEM_LOG: case DMSH_VK_KIND_UNKNOWN: return 0;
        default: break;
    }
    return 1;
}
// A game barrier the replay met (vka_exec.c); kept: taken inside the open pass (vka_rp_game_barrier). One not taken there ended the pass with a full barrier, or came
// with no pass open: the entries the look-ahead made past it would have run before the work it orders, so they go (the next mesh draw looks ahead again from there)
void vka_memu_bar_met(int kept) {
    if (kept) { if (MB.bars < 65535) MB.bars++; return; }
    vka_memu_n_dropped += (uint64_t)vka_memu_order_cut(&MB.o, MB.bar, MB.bars);
}
// The record being replayed: its entry (the next of its record from the batch's cursor, taken), NULL when the batch has none left for it
void vka_memu_cur(const uint8_t *p) { int i = vka_memu_order_take(&MB.o, p); g_memu_cur = i < 0 ? NULL : &MB.e[i]; }
int vka_memu_on(void) { return V.memu; }
int vka_memu_has(const uint8_t *p) { return vka_memu_order_find(&MB.o, p) >= 0; }   // the batch still has an entry for a meeting of record p
static memu_ent *memu_find(void) { return g_memu_cur; }   // the entry of the draw being replayed (vka_memu_cur), NULL none
static void memu_write(uint32_t binding, VkBuffer b, VkDeviceSize off, VkDeviceSize range) {
    if (g_w.n == 512) return;
    uint32_t k = g_w.n++;
    g_w.bi[k] = (VkDescriptorBufferInfo){b, off, range};
    g_w.w[k] = (VkWriteDescriptorSet){VK_STRUCTURE_TYPE_WRITE_DESCRIPTOR_SET, .dstBinding = binding, .descriptorCount = 1, .descriptorType = VK_DESCRIPTOR_TYPE_STORAGE_BUFFER, .pBufferInfo = &g_w.bi[k]};
}
static void memu_bind_arena(void) { memu_write(VKA_MEMU_ARENA_BINDING, MB.arena, 0, VK_WHOLE_SIZE); }
// A compute form's dispatch: its stage's bindings walked with the replay state of its draw, the arena and the records, its record's index, its indirect arguments
static int memu_dispatch(const vka_dstate *d, int st, vka_shader *cs, const vka_layout *lay, VkPipeline p, int idx, uint32_t argw) {
    vka_res *r = g_wk.r[5]; int pool = 0; char why[200];
    int n = vka_walk(&d->b, st, cs->e, cs->b, cs->lib->h->ssbo_align, V.sb_align, rd_cb, NULL, r, 512, &pool, why, sizeof why);
    if (n < 0) { static _Atomic int k; if (atomic_fetch_add(&k, 1) < 8) VRED("%s shader through compute %016llx: %s; skipped", st == 6 ? "task" : "mesh", (unsigned long long)cs->key, why); return 0; }
    for (int i = 0; i < n; i++) if ((r[i].what == VKA_R_TEX || r[i].what == VKA_R_IMG) && r[i].tid && (vka_tex_id_pending_rec(r[i].tid, r[i].dim) || (r[i].what == VKA_R_IMG && vka_tex_id_storage_pending(r[i].tid))))
        vka_tex_id_view(r[i].tid, g_cb, r[i].dim, wbf_view_of_binding(r[i].what == VKA_R_IMG, r[i].flags, DMSH_VK_BF_RW), NULL);   // (images first used: made now, outside the pass)
    g_w.n = 0;
    if (!stage_writes(d, st, cs, r, n, pool, NULL, 0)) return 0;
    if (g_w.n > 510) { VRED_ONCE("mesh dispatch has no room for arena and record descriptors"); return 0; }
    memu_write(VKA_MEMU_ARENA_BINDING, MB.arena, 0, VK_WHOLE_SIZE);
    memu_write(VKA_MEMU_REC_BINDING, MB.rec.buf, MB.rec.off, (VkDeviceSize)MEMU_MAX * VKA_MEMU_REC_WORDS * 4);
    if (!sets_push(lay, VK_PIPELINE_BIND_POINT_COMPUTE, pool)) return 0;
    uint32_t pc[4] = {(uint32_t)idx, 0, 0, 0};
    vk.vkCmdPushConstants(g_cb, lay->layout, VK_SHADER_STAGE_COMPUTE_BIT, 0, VKA_MEMU_PUSH_BYTES, pc);
    vk.vkCmdBindPipeline(g_cb, VK_PIPELINE_BIND_POINT_COMPUTE, p);
    vk.vkCmdDispatchIndirect(g_cb, MB.rec.buf, MB.rec.off + ((VkDeviceSize)idx * VKA_MEMU_REC_WORDS + argw) * 4);
    return 1;
}
// A helper pass over the batch's records (setup: one invocation each; distribution: one workgroup each)
static int memu_helper(int dist) {
    VkPipeline ps, pd; VkPipelineLayout pl; VkDescriptorSetLayout sl; if (!vka_memu_helpers(&ps, &pd, &pl, &sl)) return 0;
    VkDescriptorBufferInfo bi[3] = {{MB.rec.buf, MB.rec.off, (VkDeviceSize)MEMU_MAX * VKA_MEMU_REC_WORDS * 4}, {MB.ctl, 0, 64}, {MB.arena, 0, VK_WHOLE_SIZE}};
    VkWriteDescriptorSet w[3];
    for (uint32_t i = 0; i < 3; i++) w[i] = (VkWriteDescriptorSet){VK_STRUCTURE_TYPE_WRITE_DESCRIPTOR_SET, .dstBinding = i, .descriptorCount = 1, .descriptorType = VK_DESCRIPTOR_TYPE_STORAGE_BUFFER, .pBufferInfo = &bi[i]};
    vk.vkCmdBindPipeline(g_cb, VK_PIPELINE_BIND_POINT_COMPUTE, dist ? pd : ps);
    if (sl) {
        // The two passes use the same buffers. Allocate once during setup,
        // then bind the same immutable set again after the task dispatches.
        if (!dist) {
            MB.set = vka_draw_set_alloc(sl);
            if (!MB.set) return 0;
            for (int i = 0; i < 3; i++) w[i].dstSet = MB.set;
            vk.vkUpdateDescriptorSets(V.dev, 3, w, 0, NULL);
        }
        vk.vkCmdBindDescriptorSets(g_cb, VK_PIPELINE_BIND_POINT_COMPUTE, pl, 0, 1, &MB.set, 0, NULL);
    } else vk.vkCmdPushDescriptorSetKHR(g_cb, VK_PIPELINE_BIND_POINT_COMPUTE, pl, 0, 3, w);
    g_pd[1].n = 0;   // (another layout bound: forget the replay's last compute push)
    uint32_t pc[4] = {0, (uint32_t)MB.o.n, MB.cap, 0};
    vk.vkCmdPushConstants(g_cb, pl, VK_SHADER_STAGE_COMPUTE_BIT, 0, 16, pc);
    vk.vkCmdDispatch(g_cb, dist ? (uint32_t)MB.o.n : ((uint32_t)MB.o.n + 63) / 64, 1, 1);
    return 1;
}
// The barriers between a batch's steps order only its own compute work (the setup, task, distribution and mesh dispatches write the records and the arena; the next step
// reads them, as shader reads and as dispatch arguments), so they are compute to compute and indirect; the last one hands the mesh output to the draws (index and vertex
// reads, the draw arguments) and the mesh shaders' own storage writes to whatever comes after: from compute (and the transfers of images first used in the batch) to
// everything. The first one stays a full barrier: it orders the work before the batch (the arena's control words cleared, the indirect records copied, the
// dispatches before). A full barrier there made the four a batch had flush and invalidate the colour and depth caches too (Turnip: the CCU), work that has none.
// A batch without a task draw has no distribution step (its setup places every mesh output), so its mesh dispatches follow the setup's barrier: two barriers and a
// dispatch fewer
static void memu_bar(int last) {
    VkMemoryBarrier mb = {VK_STRUCTURE_TYPE_MEMORY_BARRIER, .srcAccessMask = VK_ACCESS_SHADER_WRITE_BIT | (last ? VK_ACCESS_TRANSFER_WRITE_BIT : 0),
                          .dstAccessMask = last ? VK_ACCESS_MEMORY_READ_BIT | VK_ACCESS_MEMORY_WRITE_BIT : VK_ACCESS_SHADER_READ_BIT | VK_ACCESS_SHADER_WRITE_BIT | VK_ACCESS_INDIRECT_COMMAND_READ_BIT};
    vk.vkCmdPipelineBarrier(g_cb, VK_PIPELINE_STAGE_COMPUTE_SHADER_BIT | (last ? VK_PIPELINE_STAGE_TRANSFER_BIT : 0),
                            last ? VK_PIPELINE_STAGE_ALL_COMMANDS_BIT : VK_PIPELINE_STAGE_COMPUTE_SHADER_BIT | VK_PIPELINE_STAGE_DRAW_INDIRECT_BIT, 0, 1, &mb, 0, NULL, 0, NULL);
    vka_memu_n_nbar++;
    if (vka_gp_active) vka_gp_mark(g_cb, __FILE_NAME__, __LINE__ + last);   // (DM_VK_GPUPROF: a step ends here)
}
// DM_VK_MEMU_PEEK=<mesh key>[,...] (diagnostic, live; with DM_VK_MESH_EMU_MAX=1, so a batch is one draw): what a mesh shader's compute form wrote.
enum { MEMU_PEEK_WORDS = 524288 };
static struct { VkBuffer buf; VkDeviceMemory mem; uint32_t *p; _Atomic int busy; int armed, pending; uint64_t key, frame;
                int late, same; VkCommandBuffer cb; VkBuffer rb, ab; VkDeviceSize ro, dro; } MP;
static _Atomic int g_memu_peeks;
static void memu_peek_arm(void) {
    char s[160]; MP.armed = 0;
    if (!vka_env_str("DM_VK_MEMU_PEEK", s, sizeof s) || !s[0] || MB.o.n != 1 || !MB.e[0].ok) return;
    char hex[17]; snprintf(hex, sizeof hex, "%016llx", (unsigned long long)MB.e[0].ms->key);
    if (!strstr(s, hex)) return;
    { uint64_t vka_frame(void); static uint64_t fr; static int nth; if (fr != vka_frame()) { fr = vka_frame(); nth = 0; }
      int want = VKA_ENV("DM_VK_MEMU_PEEK_NTH", 0); nth++; if (want && nth != want) return; }
    if (atomic_load(&g_memu_peeks) >= VKA_ENV("DM_VK_MEMU_PEEK_LINES", 6) || atomic_load(&MP.busy)) return;
    if (!MP.buf) {
        VkBufferCreateInfo bi = {VK_STRUCTURE_TYPE_BUFFER_CREATE_INFO, .size = MEMU_PEEK_WORDS * 8, .usage = VK_BUFFER_USAGE_TRANSFER_DST_BIT}; VkMemoryRequirements mr; void *q = NULL;
        if (vk.vkCreateBuffer(V.dev, &bi, NULL, &MP.buf)) { MP.buf = VK_NULL_HANDLE; return; }
        vk.vkGetBufferMemoryRequirements(V.dev, MP.buf, &mr);
        uint32_t t = vka_mem_type(mr.memoryTypeBits, VK_MEMORY_PROPERTY_HOST_VISIBLE_BIT | VK_MEMORY_PROPERTY_HOST_COHERENT_BIT, 0);
        VkMemoryAllocateInfo ai = {VK_STRUCTURE_TYPE_MEMORY_ALLOCATE_INFO, .allocationSize = mr.size, .memoryTypeIndex = t};
        if (t == UINT32_MAX || vk.vkAllocateMemory(V.dev, &ai, NULL, &MP.mem) || vk.vkBindBufferMemory(V.dev, MP.buf, MP.mem, 0) || vk.vkMapMemory(V.dev, MP.mem, 0, VK_WHOLE_SIZE, 0, &q)) {
            vk.vkDestroyBuffer(V.dev, MP.buf, NULL); MP.buf = VK_NULL_HANDLE; return; }
        MP.p = q;
    }
    uint64_t vka_frame(void);
    atomic_fetch_add(&g_memu_peeks, 1); atomic_store(&MP.busy, 1); MP.armed = 1; MP.key = MB.e[0].ms->key; MP.frame = vka_frame();
}
static void memu_peek_copy(void) {
    if (!MP.armed) return;
    VkBufferCopy c0 = {MB.rec.off, 0, VKA_MEMU_REC_WORDS * 4}, c1 = {0, VKA_MEMU_REC_WORDS * 4, (VkDeviceSize)(MEMU_PEEK_WORDS - VKA_MEMU_REC_WORDS) * 4};
    vk.vkCmdCopyBuffer(g_cb, MB.rec.buf, MP.buf, 1, &c0); vk.vkCmdCopyBuffer(g_cb, MB.arena, MP.buf, 1, &c1);
    MP.armed = 0; MP.pending = 1;
    MP.late = 1; MP.same = 0; MP.cb = g_cb; MP.rb = MB.rec.buf; MP.ab = MB.arena; MP.ro = MB.rec.off; MP.dro = 0;
    VLOG("memu peek: frame %llu mesh %016llx batch: number %d of its command buffer, %d draws, records at %llu of their buffer%s", (unsigned long long)MP.frame, (unsigned long long)MP.key,
         MB.nth, MB.o.n, (unsigned long long)MB.rec.off, MB.staged ? ", copied there from the replay's staging (DM_VK_MEMU_STAGE)" : ", written in place");
}
static void memu_peek_drawn(const memu_ent *e, VkDeviceSize ro) {
    if (MP.late != 1) return;
    MP.same = (e == &MB.e[0]) | (MB.rec.buf == MP.rb && MB.rec.off == MP.ro) << 1 | (MB.arena == MP.ab) << 2 | (g_cb == MP.cb) << 3; MP.dro = ro;
    MP.late = e == &MB.e[0] && g_cb == MP.cb ? 2 : -2;
}
static void memu_peek_late(void) {
    if (MP.late != 2) return;
    if (g_cb != MP.cb) { MP.late = -1; return; }
    VkBufferCopy c0 = {MP.ro, (VkDeviceSize)MEMU_PEEK_WORDS * 4, VKA_MEMU_REC_WORDS * 4}, c1 = {0, (VkDeviceSize)MEMU_PEEK_WORDS * 4 + VKA_MEMU_REC_WORDS * 4, (VkDeviceSize)(MEMU_PEEK_WORDS - VKA_MEMU_REC_WORDS) * 4};
    vk.vkCmdCopyBuffer(g_cb, MP.rb, MP.buf, 1, &c0); vk.vkCmdCopyBuffer(g_cb, MP.ab, MP.buf, 1, &c1);
    MP.late = 3;
}
static void memu_peek_done(void *arg) {
    (void)arg; const uint32_t *r = MP.p, *a = MP.p + VKA_MEMU_REC_WORDS; uint32_t aw = MEMU_PEEK_WORDS - VKA_MEMU_REC_WORDS;
    uint32_t vw = r[VKA_MEMU_R_VW], maxv = r[VKA_MEMU_R_MAXV], tot = r[VKA_MEMU_R_TOTAL], vb = r[VKA_MEMU_R_VBASE], pb = r[VKA_MEMU_R_PBASE], dv = r[VKA_MEMU_R_DRAWV];
    VLOG("memu peek: frame %llu mesh %016llx record: count %u first %u flags %#x vstride %u pstride %u vw %u maxv %u drawv %u; out: total %u want %u vbase %u pbase %u, dispatch %u %u %u, draw %u %u %u %d %u",
         (unsigned long long)MP.frame, (unsigned long long)MP.key, r[VKA_MEMU_R_COUNT], r[VKA_MEMU_R_FIRST], r[VKA_MEMU_R_FLAGS], r[VKA_MEMU_R_VSTRIDE], r[VKA_MEMU_R_PSTRIDE], vw, maxv, dv, tot,
         r[VKA_MEMU_R_WANT], vb, pb, r[VKA_MEMU_R_MESH_X], r[VKA_MEMU_R_MESH_X + 1], r[VKA_MEMU_R_MESH_X + 2], r[VKA_MEMU_R_DRAW], r[VKA_MEMU_R_DRAW + 1], r[VKA_MEMU_R_DRAW + 2], (int)r[VKA_MEMU_R_DRAW + 3], r[VKA_MEMU_R_DRAW + 4]);
    if (r[VKA_MEMU_R_FLAGS] & VKA_MEMU_F_TASK) {
        uint32_t nt = r[VKA_MEMU_R_NTASK], cb = r[VKA_MEMU_R_COUNTS], py = r[VKA_MEMU_R_PAYLOAD], wt = r[VKA_MEMU_R_WT]; char b[700]; size_t o = 0; b[0] = 0;
        for (uint32_t t = 0; t < nt && t < 24 && cb + t < aw && o + 12 < sizeof b; t++) o += (size_t)snprintf(b + o, sizeof b - o, " %u", a[cb + t]);
        VLOG("memu peek: frame %llu mesh %016llx tasks: %u dispatched (%u %u %u), payload at %u (%u words each), offsets at %u:%s", (unsigned long long)MP.frame, (unsigned long long)MP.key, nt,
             r[VKA_MEMU_R_TASK_X], r[VKA_MEMU_R_TASK_X + 1], r[VKA_MEMU_R_TASK_X + 2], py, wt, cb, b);
        for (uint32_t t = 0; t < nt && t < 4; t++) { o = 0; b[0] = 0;
            for (uint32_t w = 0; w < wt && w < 24 && (uint64_t)py + (uint64_t)t * wt + w < aw && o + 12 < sizeof b; w++) o += (size_t)snprintf(b + o, sizeof b - o, " %08x", a[py + t * wt + w]);
            VLOG("memu peek: frame %llu mesh %016llx task %u payload:%s", (unsigned long long)MP.frame, (unsigned long long)MP.key, t, b); }
    }
    uint32_t nv = tot * maxv, got = 0, zero = 0, behind = 0, bad = 0; float lo[3] = {1e30f, 1e30f, 1e30f}, hi[3] = {-1e30f, -1e30f, -1e30f};
    if (vw >= 4) for (uint32_t v = 0; v < nv && (uint64_t)vb + (uint64_t)(v + 1) * vw <= aw; v++, got++) {
        float f[4]; memcpy(f, a + vb + v * vw, 16);
        if (!(a[vb + v * vw] | a[vb + v * vw + 1] | a[vb + v * vw + 2] | a[vb + v * vw + 3])) { zero++; continue; }
        if (!(f[0] == f[0] && f[1] == f[1] && f[2] == f[2] && f[3] == f[3]) || f[3] > 1e30f || f[3] < -1e30f) { bad++; continue; }
        if (f[3] <= 0) { behind++; continue; }
        for (int k = 0; k < 3; k++) { float q = f[k] / f[3]; if (q < lo[k]) lo[k] = q; if (q > hi[k]) hi[k] = q; }
    }
    char first[400]; size_t o = 0; first[0] = 0;
    for (uint32_t w = 0; w < vw && w < 28 && vb + w < aw && o + 16 < sizeof first; w++) { float f; memcpy(&f, a + vb + w, 4); o += (size_t)snprintf(first + o, sizeof first - o, " %.4g", f); }
    VLOG("memu peek: frame %llu mesh %016llx positions: %u of %u read, %u all zero, %u w <= 0, %u not finite; after the divide x %g..%g y %g..%g z %g..%g; vertex 0:%s", (unsigned long long)MP.frame,
         (unsigned long long)MP.key, got, nv, zero, behind, bad, lo[0], hi[0], lo[1], hi[1], lo[2], hi[2], first);
    uint32_t nt = (r[VKA_MEMU_R_FLAGS] & VKA_MEMU_F_INDEXED) ? tot * dv / 3 : 0, tg = 0, deg = 0, ccw = 0, cw = 0, in = 0, oob = 0, imin = UINT32_MAX, imax = 0, base = vw ? vb / vw : 0;
    for (uint32_t t = 0; t < nt && pb + (t + 1) * 3 <= aw; t++, tg++) {
        const uint32_t *ix = a + pb + t * 3; float p[3][4]; int ok = 1;
        for (int k = 0; k < 3; k++) { if (ix[k] < imin) imin = ix[k]; if (ix[k] > imax) imax = ix[k];
            uint64_t at = (uint64_t)ix[k] * vw; if (ix[k] < base || at + 4 > aw) { ok = 0; continue; } memcpy(p[k], a + at, 16); if (!(p[k][3] > 0)) ok = 0; }
        if (ix[0] == ix[1] || ix[1] == ix[2] || ix[0] == ix[2]) { deg++; continue; }
        if (!ok) { oob++; continue; }
        float x0 = p[0][0] / p[0][3], y0 = p[0][1] / p[0][3], x1 = p[1][0] / p[1][3], y1 = p[1][1] / p[1][3], x2 = p[2][0] / p[2][3], y2 = p[2][1] / p[2][3];
        float ar = (x1 - x0) * (y2 - y0) - (x2 - x0) * (y1 - y0); if (ar > 0) ccw++; else if (ar < 0) cw++; else deg++;
        if (x0 > -1 && x0 < 1 && y0 > -1 && y0 < 1) in++;
    }
    VLOG("memu peek: frame %llu mesh %016llx triangles: %u of %u read, %u degenerate, %u with a corner behind the eye or outside what was read, %u positive area, %u negative area, %u with corner 0 inside the clip square; indices %u..%u (vertex base %u)",
         (unsigned long long)MP.frame, (unsigned long long)MP.key, tg, nt, deg, oob, ccw, cw, in, imin, imax, base);
    {
        int late = MP.late; MP.late = 0;
        if (late == 3) {
            const uint32_t *q = MP.p + MEMU_PEEK_WORDS; uint32_t used = pb + nt * 3, nd = 0, first = 0, rd = 0; if (used > aw) used = aw;
            for (uint32_t w = 0; w < VKA_MEMU_REC_WORDS; w++) rd += q[w] != r[w];
            for (uint32_t w = 0; w < used; w++) if (q[VKA_MEMU_REC_WORDS + w] != a[w]) { if (!nd) first = w; nd++; }
            VLOG("memu peek: frame %llu mesh %016llx after its draw's pass: %u of the record's 32 words differ (draw then %u %u %u %d %u), %u of the arena's %u words differ (the first at %u: %08x then %08x); the draw: entry, record, arena, part %#x (15 = the batch's), its arguments at %llu of the record buffer (the record's at %llu)",
                 (unsigned long long)MP.frame, (unsigned long long)MP.key, rd, q[VKA_MEMU_R_DRAW], q[VKA_MEMU_R_DRAW + 1], q[VKA_MEMU_R_DRAW + 2], (int)q[VKA_MEMU_R_DRAW + 3], q[VKA_MEMU_R_DRAW + 4], nd, used, first,
                 nd ? a[first] : 0, nd ? q[VKA_MEMU_REC_WORDS + first] : 0, (unsigned)MP.same, (unsigned long long)MP.dro, (unsigned long long)(MP.ro + VKA_MEMU_R_DRAW * 4));
        } else VLOG("memu peek: frame %llu mesh %016llx no copy after its draw's pass (%d: 1 no draw came, 2 its pass was still open, -1 the part ended first, -2 the draw was not the batch's: %#x)",
                    (unsigned long long)MP.frame, (unsigned long long)MP.key, late, (unsigned)MP.same);
    }
    atomic_store(&MP.busy, 0);
}
void vka_memu_peek_commit(uint64_t fence) { if (MP.pending) { MP.pending = 0; vka_after(fence, memu_peek_done, NULL); } }
// The batch's records reach the GPU's copy of them: with DM_VK_MEMU_STAGE (live; default on Qualcomm's driver) the "in" words the replay wrote, copied from a piece of
// scratch into the records by vkCmdCopyBuffer; then each indirect draw's {count, first} from guest memory.
static void memu_stage(void) {
    MB.words = (uint32_t *)MB.rec.ptr;
    if (MB.staged) {
        VkDeviceSize n = (VkDeviceSize)MB.o.n * VKA_MEMU_REC_WORDS * 4; vka_span s;
        if (vka_scratch(n, 16, &s)) { MB.words = (uint32_t *)s.ptr; memcpy(s.ptr, g_memu_in, (size_t)n); VkBufferCopy c = {s.off, MB.rec.off, n}; vk.vkCmdCopyBuffer(g_cb, s.buf, MB.rec.buf, 1, &c); }
        else memcpy(MB.rec.ptr, g_memu_in, (size_t)n);
    }
    for (int i = 0; i < MB.o.n; i++) if (MB.e[i].ib) {
        VkBufferCopy c = {MB.e[i].io, MB.rec.off + ((VkDeviceSize)MB.e[i].rec * VKA_MEMU_REC_WORDS + VKA_MEMU_R_COUNT) * 4, 8}; vk.vkCmdCopyBuffer(g_cb, MB.e[i].ib, MB.rec.buf, 1, &c);
    }
}
enum { MEMU_BEGIN, MEMU_ADD, MEMU_SETUP, MEMU_TASK, MEMU_DIST, MEMU_MESH, MEMU_END };
// Phase MEMU_ADD returns 0 when the look-ahead stops before this draw (bars: the game barriers the look-ahead crossed before it; its shaders are not hoistable), else 1
int vka_memu_batch(int phase, const vka_dstate *d, const p_draw *dw, const uint8_t *p, int idx, int bars) {
    if (phase == MEMU_BEGIN) { vka_memu_order_reset(&MB.o); MB.live = 0; MB.bound = 0; MB.ntask = 0; MB.bars = 0; g_memu_cur = NULL; return 1; }
    if (phase == MEMU_ADD) {
        if (MB.o.n == MEMU_MAX || !g_cb) return 1;
        vka_shader *ts = NULL, *ms = NULL; unsigned bad = 0;
        const prog_t *mp = d->bst[7];   // (as draw_body: the fragment stage's program when it has a mesh shader)
        { vka_shader *m = NULL; unsigned b2 = 0; if (d->bst[1] && d->bst[1] != mp && resolve(d->bst[1], 7, &m, &b2) && (m || (b2 & 1u << 7))) mp = d->bst[1]; }
        int res = resolve(mp, 6, &ts, &bad) && resolve(mp, 7, &ms, &bad) && !bad && ms;
        if (bars > 0 && (!res || !memu_hoistable(ts) || !memu_hoistable(ms))) return 0;
        if (!MB.live) {
            MB.live = -1;
            int sa = V.sb_align > 64 ? (int)V.sb_align : 64;
            VkDeviceSize rb = (VkDeviceSize)MEMU_MAX * VKA_MEMU_REC_WORDS * 4;
            MB.staged = vka_memu_staged();   // (memu_stage)
            if (!vka_scratch(rb, (VkDeviceSize)sa, &MB.rec)) return 1;
            MB.in = MB.staged ? g_memu_in : (uint32_t *)MB.rec.ptr;
            vka_disp_settle(g_cb);   // (the dispatches before write what the batch reads: indirect records, buffers)
            MB.live = 1;
            { static VkCommandBuffer cb; static int n; if (cb != g_cb) { cb = g_cb; n = 0; } MB.nth = ++n; }
        }
        if (MB.live < 0) return 1;
        int ei = vka_memu_order_add(&MB.o, p); if (ei < 0) return 1;
        memu_ent *E = &MB.e[ei]; memset(E, 0, sizeof *E); E->rec = ei;
        MB.bar[ei] = (uint16_t)(bars < 65535 ? bars : 65535); if (bars > 0) vka_memu_n_cross++;
        uint32_t *r = MB.in + (size_t)E->rec * VKA_MEMU_REC_WORDS; memset(r, 0, VKA_MEMU_REC_WORDS * 4);
        if (!res) return 1;
        vka_memu_sh *mi = vka_memu_of(ms), *ti = ts ? vka_memu_of(ts) : NULL;
        if (!mi || (ts && !ti)) return 1;
        E->ts = ts; E->ms = ms; E->vs = vka_memu_vs_of(ms); E->mcs = vka_memu_cs_of(ms, !vka_depth_zero()); E->tcs = ts ? vka_memu_cs_of(ts, 0) : NULL;
        if (!E->vs || !E->mcs || (ts && !E->tcs)) return 1;
        vka_shader *c5[VKA_NSTAGE] = {0};
        // The draw's compute pipelines. In a pass whose targets the game draws every frame (g_memu_redrawn: this runs before the pass opens, so vka_pso_redrawn is
        // still the pass before's; vka_draw.c vka_rt_redrawn) they are asked for as a dispatch's are: with DM_VK_CS_ASYNC one the map and the pipeline cache lack
        // is made in the background and the draw left out until it is there (the zeroed record draws nothing), as a draw waiting for its graphics pipeline is.
        VkPipeline (*csp)(vka_shader *, const vka_layout *) = g_memu_redrawn ? vka_cs_pipeline_frame : vka_cs_pipeline;
        int lm, lt = 1, wm = 0, wt = 0;
        vka_cs_memu = 1;   // (counted apart from the game's dispatches: vka_pso.c g_csw_m_n)
        c5[5] = E->mcs; lm = vka_layout_of(c5, 1, &E->ml); if (lm) { E->mp = csp(E->mcs, &E->ml); wm = vka_pso_wait; }
        if (ts) { c5[5] = E->tcs; lt = vka_layout_of(c5, 1, &E->tl); if (lt) { E->tp = csp(E->tcs, &E->tl); wt = vka_pso_wait; } }
        vka_cs_memu = 0;
        if (!lm || !lt || !E->mp || (ts && !E->tp)) { E->pso_wait = lm && lt && vkpg_memu_waits(E->mp != VK_NULL_HANDLE, wm, ts != NULL, E->tp != VK_NULL_HANDLE, wt); return 1; }
        vka_memu_rec_mesh(&mi->L, r);
        r[VKA_MEMU_R_FLAGS] |= ts ? VKA_MEMU_F_TASK : 0; r[VKA_MEMU_R_WT] = ts ? ti->L.payload_words : 0;
        r[VKA_MEMU_R_MAXG] = V.cs_groups < 65535 ? V.cs_groups : 65535;
        if (dw->ind) {   // {count, first}, as the GPU holds it now
            VkBuffer b; VkDeviceSize o;
            if (!vka_addr(dw->ind, 8, &b, &o, NULL) || (o & 3)) { static _Atomic int k; if (atomic_fetch_add(&k, 1) < 4) VRED("indirect mesh draw record at %#llx not in placed guest RAM: skipped", (unsigned long long)dw->ind); return 1; }
            E->ib = b; E->io = o;   // (copied at MEMU_SETUP, after the records themselves: memu_stage)
        } else { r[VKA_MEMU_R_COUNT] = dw->count > 0 ? (uint32_t)dw->count : 0; r[VKA_MEMU_R_FIRST] = dw->first > 0 ? (uint32_t)dw->first : 0; }
        MB.bound = vka_memu_bound(MB.bound, dw->ind ? 0 : r[VKA_MEMU_R_COUNT],
                                  r[VKA_MEMU_R_VSTRIDE], r[VKA_MEMU_R_PSTRIDE], r[VKA_MEMU_R_VW],
                                  r[VKA_MEMU_R_FLAGS] & VKA_MEMU_F_INTERLEAVED, ts || dw->ind);
        E->indexed = mi->L.indexed; E->points = mi->L.points; E->ok = 1; MB.ntask += ts != NULL;
        return 1;
    }
    if (MB.live <= 0 || !MB.o.n) return 1;
    switch (phase) {
    case MEMU_SETUP:
        if (!vka_memu_arena(g_cb, MB.bound, &MB.arena, &MB.ctl, &MB.cap)) {
            MB.live = -1;
            vka_memu_order_reset(&MB.o);
            return 1;
        }
        memu_peek_arm(); memu_stage();
        vka_barrier(g_cb);
        if (!memu_helper(0)) {
            // Helper setup failed. Keep the entries for replay to
            // consume without ever reading their unwritten indirect arguments.
            for (int i = 0; i < MB.o.n; i++) MB.e[i].ok = 0;
            MB.live = -1;
            return 1;
        }
        memu_bar(0);
        break;
    case MEMU_TASK:
        if (idx < MB.o.n && MB.e[idx].ok && MB.e[idx].tcs &&
            !memu_dispatch(d, 6, MB.e[idx].tcs, &MB.e[idx].tl, MB.e[idx].tp, idx, VKA_MEMU_R_TASK_X)) {
            // The distribution pass would read unwritten counts from a previous batch.
            // These host-coherent input words are finalized before command submission: the records' own, or the copy they are filled from (memu_stage).
            uint32_t *r = MB.words + idx * VKA_MEMU_REC_WORDS;
            r[VKA_MEMU_R_FLAGS] |= VKA_MEMU_F_SKIP;
            MB.e[idx].ok = 0;
            MB.ntask--;
        }
        break;
    case MEMU_DIST: if (MB.ntask) { memu_bar(0); memu_helper(1); memu_bar(0); } break;
    case MEMU_MESH:
        if (idx < MB.o.n && MB.e[idx].ok)
            MB.e[idx].ok = memu_dispatch(d, 7, MB.e[idx].mcs, &MB.e[idx].ml, MB.e[idx].mp, idx, VKA_MEMU_R_MESH_X);
        break;
    case MEMU_END: memu_bar(1); memu_peek_copy(); vka_memu_n_batches++; vka_memu_n_draws += (uint64_t)MB.o.n; break;
    }
    return 1;
}
