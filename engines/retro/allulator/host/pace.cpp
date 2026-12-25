#include "pace.h"

#include <android/performance_hint.h>
#include <sys/system_properties.h>
#include <dirent.h>
#include <sched.h>
#include <sys/resource.h>
#include <unistd.h>

#include <algorithm>
#include <chrono>
#include <cstdio>
#include <cstdlib>
#include <cstring>
#ifdef ALLULATOR_VITA
#include <android/log.h>
#define PACE_LOG(...) __android_log_print(ANDROID_LOG_INFO, "pace", __VA_ARGS__)
#else
#include "log.h"
#define PACE_LOG(...) LOGI(__VA_ARGS__)
#endif

namespace retro {
namespace {

constexpr int STEP_S = 3;
constexpr double BUSY = 0.12;       // of one core: what a game's threads use, and none of the app's others
constexpr size_t MOST = 12;         // threads in one session: more is no longer a hint
constexpr double ROOM = 0.9;        // of a picture's time: the rest is for the sound and the screen

long number(const char* path) {
    long v = 0;
    if (FILE* f = fopen(path, "re")) { if (fscanf(f, "%ld", &v) != 1) v = 0; fclose(f); }
    return v;
}

std::vector<CpuCore> cores() {
    std::vector<CpuCore> all(size_t(std::clamp(sysconf(_SC_NPROCESSORS_CONF), 1L, 64L)));
    char path[96];
    for (size_t c = 0; c < all.size(); c++) {
        snprintf(path, sizeof path, "/sys/devices/system/cpu/cpu%zu/cpufreq/cpuinfo_max_freq", c);
        all[c].top = number(path);
        snprintf(path, sizeof path, "/sys/devices/system/cpu/cpu%zu/cpufreq/scaling_max_freq", c);
        all[c].allowed = number(path);
    }
    return all;
}

uint64_t whole() { const long n = std::clamp(sysconf(_SC_NPROCESSORS_CONF), 1L, 64L); return n == 64 ? ~0ull : (1ull << n) - 1; }

uint64_t coresOf(int thread) {
    cpu_set_t set;
    CPU_ZERO(&set);
    if (sched_getaffinity(thread, sizeof set, &set) != 0) return 0;
    uint64_t bits = 0;
    for (int c = 0; c < 64; c++) if (CPU_ISSET(c, &set)) bits |= 1ull << c;
    return bits;
}

void place(int thread, uint64_t bits) {
    cpu_set_t set;
    CPU_ZERO(&set);
    for (int c = 0; c < 64; c++) if (bits >> c & 1) CPU_SET(c, &set);
    sched_setaffinity(thread, sizeof set, &set);
}

/** For measuring on a phone, without a new build: `adb shell setprop debug.allulator.pace off`. */
bool off() {
    char v[PROP_VALUE_MAX] = "";
    __system_property_get("debug.allulator.pace", v);
    return !strcmp(v, "off");
}

}  // namespace

Pace::~Pace() {
    { std::lock_guard<std::mutex> l(lock); ends = true; }
    wake.notify_all();
    if (watcher.joinable()) watcher.join();
    if (hints) APerformanceHint_closeSession(hints);
}

void Pace::start() {
    std::lock_guard<std::mutex> l(lock);
    if (!watcher.joinable()) watcher = std::thread([this] { watch(); });
}

void Pace::picture(int64_t worked, int64_t time) {
    if (worked <= 0 || time <= 0) return;
    { std::lock_guard<std::mutex> l(lock); target = int64_t(double(time) * ROOM); own = gettid(); }
    if (!told) { told = target; start(); }
    std::unique_lock<std::mutex> l(sessionLock, std::try_to_lock);   // the watcher makes a new session: this picture is not worth waiting for
    if (!l || !hints) return;
    if (std::abs(told - target) * 50 > told) { APerformanceHint_updateTargetWorkDuration(hints, target); told = target; }
    APerformanceHint_reportActualWorkDuration(hints, worked);
}

void Pace::watch() {
    pthread_setname_np(pthread_self(), "pace");
    setpriority(PRIO_PROCESS, 0, 10);
    auto last = std::chrono::steady_clock::now();
    std::unique_lock<std::mutex> l(lock);
    while (!ends) {
        l.unlock();
        const auto now = std::chrono::steady_clock::now();
        look(std::chrono::duration<double>(now - last).count());
        last = now;
        l.lock();
        wake.wait_for(l, std::chrono::seconds(STEP_S), [this] { return ends; });
    }
}

/** Which threads worked in the last seconds, and where they belong. */
void Pace::look(double seconds) {
    const bool rests = off();
    const uint64_t all = whole(), was = put;
    const std::vector<CpuCore> phone = cores();
    const uint64_t use = rests ? 0 : gameCores(phone.data(), int(phone.size()), was);
    const double tick = 1.0 / double(sysconf(_SC_CLK_TCK));
    std::map<int, long> now;
    std::vector<std::pair<double, int>> busy;
    DIR* dir = opendir("/proc/self/task");
    if (!dir) return;
    while (const dirent* e = readdir(dir)) {
        const int thread = atoi(e->d_name);
        if (thread <= 0) continue;
        char path[64], line[512];
        snprintf(path, sizeof path, "/proc/self/task/%d/stat", thread);
        FILE* f = fopen(path, "re");
        if (!f) continue;
        const size_t n = fread(line, 1, sizeof line - 1, f);
        fclose(f);
        line[n] = 0;
        const char* after = strrchr(line, ')');   // the name before it may have spaces and brackets
        unsigned long user = 0, system = 0;
        if (!after || sscanf(after + 1, " %*c %*d %*d %*d %*d %*d %*u %*u %*u %*u %*u %lu %lu", &user, &system) != 2) continue;
        now[thread] = long(user + system);
        const auto before = used.find(thread);
        if (before != used.end() && seconds > 0.5) {
            const double part = double(now[thread] - before->second) * tick / seconds;
            if (part >= BUSY) busy.emplace_back(part, thread);
        }
    }
    closedir(dir);
    used = std::move(now);
    std::sort(busy.rbegin(), busy.rend());
    std::set<int> threads;
    for (const auto& [part, thread] : busy) if (threads.size() < MOST) threads.insert(thread);

    // Only what stands where Android or this put it: a core may choose for its threads itself
    for (const auto& [thread, time] : used) {
        const uint64_t at = coresOf(thread), to = use && threads.count(thread) ? use : all;
        if (at == to || (at != all && at != was)) continue;
        if (to == all && at == was && use == was && was) continue;   // it only rests for a moment
        place(thread, to);
    }
    put = use;
    if (use != was) PACE_LOG("pace: %d busy threads, cores %llx of %llx%s", int(threads.size()), static_cast<unsigned long long>(use ? use : all), static_cast<unsigned long long>(all), rests ? " (off)" : "");
    int game;
    { std::lock_guard<std::mutex> l(lock); game = own; }
    if (!game) return;
    if (rests) threads.clear(); else if (!threads.empty()) threads.insert(game);
    session(threads);
}

/** Android's performance hints for these threads. A thread that only rests stays in: a new session begins from nothing. */
void Pace::session(const std::set<int>& threads) {
    std::set<int> want;
    for (const int t : hinted) if (used.count(t) && !threads.empty()) want.insert(t);
    for (const int t : threads) want.insert(t);
    if (want == hinted) return;
    if (want.size() > MOST + 4) want = threads;
    int64_t time;
    { std::lock_guard<std::mutex> l(lock); time = target; }
    APerformanceHintManager* manager = APerformanceHint_getManager();
    const std::vector<int32_t> list(want.begin(), want.end());
    APerformanceHintSession* made = manager && !list.empty() ? APerformanceHint_createSession(manager, list.data(), list.size(), time) : nullptr;
    PACE_LOG("pace: hints for %d threads, %.1f ms a picture%s", int(list.size()), double(time) / 1e6, made || list.empty() ? "" : " (the phone has none)");
    std::lock_guard<std::mutex> l(sessionLock);
    std::swap(hints, made);
    if (made) APerformanceHint_closeSession(made);
    told = time;
    hinted = std::move(want);
}

}  // namespace retro
