#pragma once
// Allulator: two passes over finished SPIR-V that take out fences Mesa's Turnip has no use for. From the owner's build, where they
// came from OdinPunk (P28, P14) and were measured on an Adreno 830. Only with Turnip (configure_driver); MACHLATOR_SG_FENCE_DROP and
// MACHLATOR_FENCE_MERGE = 0 / 1 decide for themselves. The shader cache keeps the module as translated, so a switch translates nothing again.

#include <atomic>
#include <cstdint>
#include <cstdlib>
#include <unordered_map>
#include <vector>

namespace machlator::gfx::metal::spirv_fences {

// Copies the module without the instructions `drop(op, words, operands)` names. 0 and no change if it does not parse.
template <typename Drop>
uint32_t filter(std::vector<uint32_t>& words, Drop drop) {
    if (words.size() < 5 || words[0] != 0x07230203u) return 0;
    std::vector<uint32_t> out(words.begin(), words.begin() + 5);
    out.reserve(words.size());
    uint32_t dropped = 0;
    for (size_t i = 5; i < words.size();) {
        const uint32_t n = words[i] >> 16;
        if (n == 0 || i + n > words.size()) return 0;
        if (drop(words[i] & 0xffffu, &words[i], n)) ++dropped;
        else out.insert(out.end(), words.begin() + static_cast<std::ptrdiff_t>(i), words.begin() + static_cast<std::ptrdiff_t>(i + n));
        i += n;
    }
    if (dropped) words.swap(out);
    return dropped;
}

constexpr uint32_t kConstant = 43, kFunctionCall = 57, kImageTexelPointer = 60, kCopyMemory = 63, kCopyMemorySized = 64,
                   kImageWrite = 99, kControlBarrier = 224, kMemoryBarrier = 225, kAtomicFirst = 227, kAtomicLast = 242, kLabel = 248;

// OpMemoryBarrier Subgroup, WorkgroupMemory (what simdgroup_barrier(mem_threadgroup) becomes): ir3 runs the shared loads and stores
// of one wave in order anyway, and pays a fence.r.w for each.
inline uint32_t drop_subgroup_shared(std::vector<uint32_t>& words) {
    std::unordered_map<uint32_t, uint32_t> constants;
    return filter(words, [&](uint32_t op, const uint32_t* w, uint32_t n) {
        if (op == kConstant && n == 4) constants[w[2]] = w[3];
        if (op != kMemoryBarrier || n != 3) return false;
        const auto scope = constants.find(w[1]), semantics = constants.find(w[2]);
        return scope != constants.end() && semantics != constants.end() && scope->second == 3u /* Subgroup */ &&
               (semantics->second & ~0x1eu) == 0x100u;  // WorkgroupMemory and ordering bits only
    });
}

// The second of two equal image fences in a block with no write, atomic, call or other barrier between them orders nothing new.
inline uint32_t merge_image(std::vector<uint32_t>& words) {
    std::unordered_map<uint32_t, uint32_t> constants;
    uint32_t scope = 0, semantics = 0;  // of the fence still in force; 0 = none
    return filter(words, [&](uint32_t op, const uint32_t* w, uint32_t n) {
        if (op == kConstant && n == 4) constants[w[2]] = w[3];
        if (op == kMemoryBarrier && n == 3) {
            const auto s = constants.find(w[2]);
            const bool image = s != constants.end() && s->second == 0x808u;  // ImageMemory | AcquireRelease
            if (image && scope == w[1] && semantics == w[2]) return true;
            scope = image ? w[1] : 0;
            semantics = image ? w[2] : 0;
        } else if (op == kLabel || op == kImageWrite || op == kFunctionCall || op == kControlBarrier || op == kMemoryBarrier ||
                   op == kCopyMemory || op == kCopyMemorySized || op == kImageTexelPointer || (op >= kAtomicFirst && op <= kAtomicLast)) {
            scope = semantics = 0;
        }
        return false;
    });
}

inline std::atomic<bool> g_drop{false}, g_merge{false};

// Before the first shader.
inline void set_wanted(bool turnip) {
    const auto wanted = [turnip](const char* name) {
        const char* v = std::getenv(name);
        return v && *v ? *v != '0' : turnip;
    };
    g_drop.store(wanted("MACHLATOR_SG_FENCE_DROP"), std::memory_order_relaxed);
    g_merge.store(wanted("MACHLATOR_FENCE_MERGE"), std::memory_order_relaxed);
}

// True: the module is no longer the one in the shader cache (TranslationInfo::post_processed).
inline bool apply(std::vector<uint32_t>& words) {
    uint32_t n = g_drop.load(std::memory_order_relaxed) ? drop_subgroup_shared(words) : 0;
    if (g_merge.load(std::memory_order_relaxed)) n += merge_image(words);
    return n != 0;
}

}  // namespace machlator::gfx::metal::spirv_fences
