// One console game: a libretro core in a process of its own, run on one thread. The window (RetroActivity) sends it what the person
// does; it answers with what the window has to show. One game for each process: the core's own state is global.

#include <android/native_window_jni.h>
#include <fcntl.h>
#include <jni.h>
#include <sys/mman.h>
#include <sys/resource.h>
#include <sys/stat.h>
#include <time.h>
#include <unistd.h>
#include <zlib.h>

#include <algorithm>
#include <atomic>
#include <cmath>
#include <condition_variable>
#include <cstdarg>
#include <cstdio>
#include <cstring>
#include <deque>
#include <dlfcn.h>
#include <functional>
#include <map>
#include <memory>
#include <mutex>
#include <string>
#include <thread>
#include <vector>

#include "gles.h"
#include "gpu.h"
#include "log.h"
#include "microphone.h"
#include "motion.h"
#include "pace.h"
#include "sound.h"

namespace retro {
namespace {

constexpr int PORTS = 8;
constexpr int FINGERS = 4;
/** A question of the Nintendo 64's core that libretro.h does not have. */
constexpr unsigned GET_CLEAR_ALL_THREAD_WAITS = 3 | 0x800000;

struct Core {
    void* library = nullptr;
#define CORE_FUNCTIONS(X) \
    X(retro_init) X(retro_api_version) X(retro_get_system_info) X(retro_get_system_av_info) X(retro_set_environment) \
    X(retro_set_video_refresh) X(retro_set_audio_sample) X(retro_set_audio_sample_batch) X(retro_set_input_poll) X(retro_set_input_state) \
    X(retro_set_controller_port_device) X(retro_reset) X(retro_run) X(retro_serialize_size) X(retro_serialize) X(retro_unserialize) \
    X(retro_load_game) X(retro_unload_game) X(retro_get_memory_data) X(retro_get_memory_size) X(retro_cheat_reset) X(retro_cheat_set)
#define DECLARE(name) decltype(&::name) name = nullptr;
    CORE_FUNCTIONS(DECLARE)
#undef DECLARE
};

struct Pad {
    std::atomic<uint32_t> buttons{0};
    std::atomic<int16_t> axes[6]{};   // left x, left y, right x, right y, left trigger, right trigger
};

/** A finger on the picture. */
struct Finger {
    std::atomic<int16_t> x{0}, y{0};   // from -0x7FFF at the picture's left and top to 0x7FFF at its right and bottom
    std::atomic<bool> down{false};
};

struct Host {
    Core core;
    Gpu gpu;
    Gles gles;
    Screen* screen = &gpu;   // the one of the two that the core draws with. Pixels that it made itself go through Vulkan
    Sound sound;
    Motion motion;
    Pace pace;

    // what the game was started with
    std::string corePath, gamePath, systemDir, saveDir, sramPath, driverDir, driverName, hookDir;
    std::map<std::string, std::string> options;    // what the person chose
    std::map<std::string, std::string> defaults;   // what the core says without a choice
    std::mutex optionLock;
    std::atomic<bool> optionsChanged{false};
    std::map<int, unsigned> devices;               // the kind of controller in each port

    // the loop
    std::mutex lock;
    std::condition_variable wake;
    std::deque<std::function<void()>> work;
    std::atomic<bool> quit{false}, paused{false};
    bool drew = false, gaveUp = false;   // a picture came; the core ended itself before any did
    std::atomic<float> speed{1.f};
    std::atomic<bool> redraw{false};
    bool once = false;   // one turn although the game is paused: what was loaded has to be seen
    bool loaded = false;
    ANativeWindow* window = nullptr;
    std::recursive_mutex windowLock;   // for [window] and [opened]
    bool opened = false;   // the GPU has the window. Before that the game's thread may be busy for long, and nobody has to wait for it

    // the core's own words
    retro_hw_render_callback hw{};
    bool wantsVulkan = false, wantsGles = false;
    const retro_hw_render_context_negotiation_interface_vulkan* negotiation = nullptr;
    retro_pixel_format format = RETRO_PIXEL_FORMAT_0RGB1555;
    double fps = 60, rate = 44100;
    float aspect = 0;
    retro_disk_control_ext_callback disk{};
    bool hasDisk = false;
    retro_frame_time_callback frameTime{};
    int64_t lastFrame = 0;   // when the last turn began, 0 after a pause
    std::string lastMessage, lastError;

    Look look;
    std::mutex lookLock;

    Pad pads[PORTS];
    Finger fingers[FINGERS];
    std::atomic<int> shown{0}, ran{0};   // pictures and turns since they were last asked for
    std::map<unsigned, std::vector<uint8_t>> kept;   // what the core had in its save memories when they were last written

    // the window
    JavaVM* vm = nullptr;
    jobject listener = nullptr;
    jmethodID onReady = nullptr, onFailed = nullptr, onEnded = nullptr, onMessage = nullptr, onRumble = nullptr, onPicture = nullptr, onMicrophone = nullptr;
    Rect told;
    std::mutex wordsLock;
    std::condition_variable wordsWake;
    std::deque<std::function<void(JNIEnv*)>> words;   // what the window has to hear
};

Host* h = nullptr;

/**
 * Tells the window something, from a thread of its own. A core may speak from any of its threads, which the Java side does not know, and
 * from a stack that it made itself, which the Java side takes for one that has run over.
 */
void say(std::function<void(JNIEnv*)> what) {
    { std::lock_guard<std::mutex> l(h->wordsLock); h->words.push_back(std::move(what)); }
    h->wordsWake.notify_one();
}

void speaker() {
    pthread_setname_np(pthread_self(), "words");
    JNIEnv* e = nullptr;
    h->vm->AttachCurrentThread(&e, nullptr);
    std::unique_lock<std::mutex> l(h->wordsLock);
    for (;;) {
        h->wordsWake.wait(l, [] { return !h->words.empty(); });
        auto what = std::move(h->words.front());
        h->words.pop_front();
        l.unlock();
        what(e);
        if (e->ExceptionCheck()) { e->ExceptionDescribe(); e->ExceptionClear(); }
        l.lock();
    }
}

/** Some cores say how things stand with every picture; the log has it once. */
void said(const char* text) {
    const std::string now = text ? text : "";
    if (now != h->lastMessage) LOGI("core says: %s", now.c_str());
    h->lastMessage = now;
}

void tell(jmethodID method) { say([method](JNIEnv* e) { e->CallVoidMethod(h->listener, method); }); }

void tell(jmethodID method, const std::string& text) {
    say([method, text](JNIEnv* e) {
        // Not NewStringUTF: what a core says may be any bytes, and a wrong one would end the process.
        const auto size = jsize(text.size());
        jbyteArray bytes = e->NewByteArray(size);
        e->SetByteArrayRegion(bytes, 0, size, reinterpret_cast<const jbyte*>(text.data()));
        e->CallVoidMethod(h->listener, method, bytes);
        e->DeleteLocalRef(bytes);
    });
}

Look look() {
    std::lock_guard<std::mutex> l(h->lookLock);
    return h->look;
}

void toldPicture() {
    const Rect r = h->screen->picture();
    if (r.x == h->told.x && r.y == h->told.y && r.w == h->told.w && r.h == h->told.h) return;
    h->told = r;
    say([r](JNIEnv* e) { e->CallVoidMethod(h->listener, h->onPicture, r.x, r.y, r.w, r.h); });
}

// ---- what the core asks ----

void RETRO_CALLCONV coreLog(retro_log_level level, const char* format, ...) {
    char line[2048];
    va_list list;
    va_start(list, format);
    vsnprintf(line, sizeof(line), format, list);
    va_end(list);
    size_t n = strlen(line);
    while (n && (line[n - 1] == '\n' || line[n - 1] == '\r')) line[--n] = 0;
    if (!n) return;
    const int to = level == RETRO_LOG_ERROR ? ANDROID_LOG_ERROR : level == RETRO_LOG_WARN ? ANDROID_LOG_WARN : level == RETRO_LOG_INFO ? ANDROID_LOG_INFO : ANDROID_LOG_DEBUG;
    writeLog(to, "AL_CORE", line);
    if (level == RETRO_LOG_ERROR) h->lastError = line;
}

bool RETRO_CALLCONV setRumble(unsigned port, retro_rumble_effect effect, uint16_t strength) {
    if (port >= PORTS) return false;
    static std::atomic<uint16_t> now[PORTS][2];
    const int which = effect == RETRO_RUMBLE_STRONG ? 0 : 1;
    if (now[port][which].exchange(strength) != strength)
        say([port, strong = jint(now[port][0].load()), weak = jint(now[port][1].load())](JNIEnv* e) { e->CallVoidMethod(h->listener, h->onRumble, jint(port), strong, weak); });
    return true;
}

int64_t now() {
    timespec t{};
    clock_gettime(CLOCK_MONOTONIC, &t);
    return int64_t(t.tv_sec) * 1'000'000'000 + t.tv_nsec;
}

void addDefault(const char* key, const char* value) {
    if (key && value) h->defaults[key] = value;
}

template <typename T> void readOptions(const T* list) {
    std::lock_guard<std::mutex> l(h->optionLock);
    for (; list && list->key; list++) addDefault(list->key, list->default_value ? list->default_value : list->values[0].value);
}

void takeTiming(const retro_system_av_info& info) {
    h->fps = info.timing.fps > 1 ? info.timing.fps : 60;
    h->rate = info.timing.sample_rate > 1000 ? info.timing.sample_rate : 44100;
    h->aspect = info.geometry.aspect_ratio;
    h->sound.rate(h->rate);
    if (h->screen == &h->gles) h->gles.size(info.geometry.max_width, info.geometry.max_height);
    {
        std::lock_guard<std::recursive_mutex> l(h->windowLock);
        if (h->window) ANativeWindow_setFrameRate(h->window, float(h->fps), ANATIVEWINDOW_FRAME_RATE_COMPATIBILITY_FIXED_SOURCE);
    }
    LOGI("core: %.3f pictures a second, %.0f Hz, shape %.3f", h->fps, h->rate, h->aspect);
}

/** The phone's clock, for cores that measure themselves. */
retro_perf_callback clocks() {
    retro_perf_callback c{};
    c.get_time_usec = []() -> retro_time_t { return now() / 1000; };
    c.get_perf_counter = []() -> retro_perf_tick_t { return retro_perf_tick_t(now()); };
    c.get_cpu_features = []() -> uint64_t { return RETRO_SIMD_NEON | RETRO_SIMD_ASIMD; };
    c.perf_log = [] {};
    c.perf_register = [](retro_perf_counter* p) { p->registered = true; };
    c.perf_start = [](retro_perf_counter* p) { p->call_cnt++; p->start = retro_perf_tick_t(now()); };
    c.perf_stop = [](retro_perf_counter* p) { p->total += retro_perf_tick_t(now()) - p->start; };
    return c;
}

bool RETRO_CALLCONV environment(unsigned command, void* data) {
    switch (command) {
        case RETRO_ENVIRONMENT_GET_LOG_INTERFACE: static_cast<retro_log_callback*>(data)->log = coreLog; return true;
        case RETRO_ENVIRONMENT_GET_CAN_DUPE: *static_cast<bool*>(data) = true; return true;
        case RETRO_ENVIRONMENT_SET_PIXEL_FORMAT: h->format = *static_cast<retro_pixel_format*>(data); return true;
        case RETRO_ENVIRONMENT_GET_SYSTEM_DIRECTORY: *static_cast<const char**>(data) = h->systemDir.c_str(); return true;
        case RETRO_ENVIRONMENT_GET_CORE_ASSETS_DIRECTORY: *static_cast<const char**>(data) = h->systemDir.c_str(); return true;
        case RETRO_ENVIRONMENT_GET_SAVE_DIRECTORY: *static_cast<const char**>(data) = h->saveDir.c_str(); return true;
        case RETRO_ENVIRONMENT_GET_LANGUAGE: *static_cast<unsigned*>(data) = RETRO_LANGUAGE_ENGLISH; return true;
        case RETRO_ENVIRONMENT_GET_USERNAME: *static_cast<const char**>(data) = "Player"; return true;
        case RETRO_ENVIRONMENT_GET_JIT_CAPABLE: *static_cast<bool*>(data) = true; return true;
        case RETRO_ENVIRONMENT_SET_SUPPORT_NO_GAME: return true;
        case RETRO_ENVIRONMENT_SET_PERFORMANCE_LEVEL: return true;

        case RETRO_ENVIRONMENT_GET_CORE_OPTIONS_VERSION: *static_cast<unsigned*>(data) = 2; return true;
        case RETRO_ENVIRONMENT_SET_CORE_OPTIONS_V2: readOptions(data ? static_cast<retro_core_options_v2*>(data)->definitions : nullptr); return true;
        case RETRO_ENVIRONMENT_SET_CORE_OPTIONS_V2_INTL: readOptions(static_cast<retro_core_options_v2_intl*>(data)->us->definitions); return true;
        case RETRO_ENVIRONMENT_SET_CORE_OPTIONS: readOptions(static_cast<const retro_core_option_definition*>(data)); return true;
        case RETRO_ENVIRONMENT_SET_CORE_OPTIONS_INTL: readOptions(static_cast<retro_core_options_intl*>(data)->us); return true;
        case RETRO_ENVIRONMENT_SET_VARIABLES: {
            std::lock_guard<std::mutex> l(h->optionLock);
            for (auto* v = static_cast<const retro_variable*>(data); v && v->key; v++) {   // "Name; first|second"
                const std::string text = v->value ? v->value : "";
                const size_t from = text.find("; ");
                if (from != std::string::npos) h->defaults[v->key] = text.substr(from + 2, text.find('|', from) - from - 2);
            }
            return true;
        }
        case RETRO_ENVIRONMENT_GET_VARIABLE: {
            auto* v = static_cast<retro_variable*>(data);
            std::lock_guard<std::mutex> l(h->optionLock);
            // The core keeps the pointer past this call: the texts live as long as their entry does.
            const auto own = h->options.find(v->key);
            const auto usual = h->defaults.find(v->key);
            v->value = own != h->options.end() ? own->second.c_str() : usual != h->defaults.end() ? usual->second.c_str() : nullptr;
            return v->value != nullptr;
        }
        case RETRO_ENVIRONMENT_SET_VARIABLE: {
            if (!data) return true;
            auto* v = static_cast<retro_variable*>(data);
            std::lock_guard<std::mutex> l(h->optionLock);
            h->options[v->key] = v->value ? v->value : "";
            return true;
        }
        case RETRO_ENVIRONMENT_GET_VARIABLE_UPDATE: *static_cast<bool*>(data) = h->optionsChanged.exchange(false); return true;
        case RETRO_ENVIRONMENT_SET_CORE_OPTIONS_DISPLAY: return true;

        case RETRO_ENVIRONMENT_GET_PREFERRED_HW_RENDER: *static_cast<unsigned*>(data) = RETRO_HW_CONTEXT_VULKAN; return true;
        case RETRO_ENVIRONMENT_SET_HW_RENDER: {
            auto* wanted = static_cast<retro_hw_render_callback*>(data);
            const auto kind = wanted->context_type;
            const bool gles = kind == RETRO_HW_CONTEXT_OPENGLES2 || kind == RETRO_HW_CONTEXT_OPENGLES3 || kind == RETRO_HW_CONTEXT_OPENGLES_VERSION;
            if (!gles && kind != RETRO_HW_CONTEXT_VULKAN) return false;
            if (gles) {
                wanted->get_current_framebuffer = [] { return h->gles.framebuffer(); };
                wanted->get_proc_address = Gles::function;
            }
            h->hw = *wanted;
            h->wantsVulkan = !gles;
            h->wantsGles = gles;
            return true;
        }
        case RETRO_ENVIRONMENT_SET_HW_RENDER_CONTEXT_NEGOTIATION_INTERFACE: {
            auto* wanted = static_cast<const retro_hw_render_context_negotiation_interface_vulkan*>(data);
            if (wanted->interface_type != RETRO_HW_RENDER_CONTEXT_NEGOTIATION_INTERFACE_VULKAN) return false;
            h->negotiation = wanted;
            return true;
        }
        case RETRO_ENVIRONMENT_GET_HW_RENDER_INTERFACE:
            if (!h->wantsVulkan) return false;
            *static_cast<const retro_hw_render_interface**>(data) = reinterpret_cast<const retro_hw_render_interface*>(h->gpu.interface());
            return true;

        case RETRO_ENVIRONMENT_SET_GEOMETRY: h->aspect = static_cast<retro_game_geometry*>(data)->aspect_ratio; return true;
        case RETRO_ENVIRONMENT_SET_SYSTEM_AV_INFO: takeTiming(*static_cast<retro_system_av_info*>(data)); return true;
        case RETRO_ENVIRONMENT_GET_AUDIO_VIDEO_ENABLE: *static_cast<int*>(data) = 1 | 2; return true;
        case RETRO_ENVIRONMENT_GET_FASTFORWARDING: *static_cast<bool*>(data) = h->speed.load() > 1.f; return true;
        case RETRO_ENVIRONMENT_GET_SAVESTATE_CONTEXT: *static_cast<int*>(data) = RETRO_SAVESTATE_CONTEXT_NORMAL; return true;

        case RETRO_ENVIRONMENT_GET_INPUT_BITMASKS: return true;
        case RETRO_ENVIRONMENT_GET_INPUT_MAX_USERS: *static_cast<unsigned*>(data) = PORTS; return true;
        case RETRO_ENVIRONMENT_SET_INPUT_DESCRIPTORS: return true;
        case RETRO_ENVIRONMENT_SET_CONTROLLER_INFO: return true;
        case RETRO_ENVIRONMENT_GET_RUMBLE_INTERFACE: static_cast<retro_rumble_interface*>(data)->set_rumble_state = setRumble; return true;

        case RETRO_ENVIRONMENT_GET_SENSOR_INTERFACE: {
            auto* to = static_cast<retro_sensor_interface*>(data);
            if (!to) return true;
            to->set_sensor_state = [](unsigned port, retro_sensor_action action, unsigned) { return port == 0 && h->motion.want(action); };
            to->get_sensor_input = [](unsigned port, unsigned id) { return port == 0 ? h->motion.read(id) : 0.f; };
            return true;
        }
        case RETRO_ENVIRONMENT_GET_MICROPHONE_INTERFACE: return microphones(static_cast<retro_microphone_interface*>(data), [] { tell(h->onMicrophone); });

        case RETRO_ENVIRONMENT_SET_FRAME_TIME_CALLBACK:
            h->frameTime = data ? *static_cast<retro_frame_time_callback*>(data) : retro_frame_time_callback{};
            return true;
        case RETRO_ENVIRONMENT_GET_PERF_INTERFACE: *static_cast<retro_perf_callback*>(data) = clocks(); return true;
        case GET_CLEAR_ALL_THREAD_WAITS:
            // Nothing here makes one of a core's threads wait for the host
            *static_cast<retro_environment_t*>(data) = [](unsigned, void*) { return true; };
            return true;

        case RETRO_ENVIRONMENT_GET_DISK_CONTROL_INTERFACE_VERSION: *static_cast<unsigned*>(data) = 1; return true;
        case RETRO_ENVIRONMENT_SET_DISK_CONTROL_INTERFACE:
            h->hasDisk = data != nullptr;
            h->disk = {};
            if (data) memcpy(&h->disk, data, sizeof(retro_disk_control_callback));
            return true;
        case RETRO_ENVIRONMENT_SET_DISK_CONTROL_EXT_INTERFACE:
            h->hasDisk = data != nullptr;
            h->disk = data ? *static_cast<retro_disk_control_ext_callback*>(data) : retro_disk_control_ext_callback{};
            return true;

        case RETRO_ENVIRONMENT_GET_MESSAGE_INTERFACE_VERSION: *static_cast<unsigned*>(data) = 1; return true;
        case RETRO_ENVIRONMENT_SET_MESSAGE: {
            said(static_cast<retro_message*>(data)->msg);
            tell(h->onMessage, h->lastMessage);
            return true;
        }
        case RETRO_ENVIRONMENT_SET_MESSAGE_EXT: {
            const auto* m = static_cast<retro_message_ext*>(data);
            said(m->msg);
            if (m->target != RETRO_MESSAGE_TARGET_LOG && m->type != RETRO_MESSAGE_TYPE_STATUS) tell(h->onMessage, h->lastMessage);
            return true;
        }
        case RETRO_ENVIRONMENT_SHUTDOWN: h->gaveUp = !h->drew; h->quit = true; return true;
        default: return false;
    }
}

void RETRO_CALLCONV video(const void* data, unsigned width, unsigned height, size_t pitch) {
    if (!data) return;   // the last picture stays
    h->shown++;
    h->drew = true;
    h->screen->frame(data == RETRO_HW_FRAME_BUFFER_VALID ? nullptr : data, width, height, pitch, h->format, h->aspect, look());
    toldPicture();
}

size_t RETRO_CALLCONV audioBatch(const int16_t* samples, size_t frames) {
    h->sound.push(samples, frames, h->speed.load());
    return frames;
}

void RETRO_CALLCONV audioSample(int16_t left, int16_t right) {
    static int16_t kept[512 * 2];
    static size_t n = 0;
    kept[n * 2] = left;
    kept[n * 2 + 1] = right;
    if (++n == 512) { audioBatch(kept, n); n = 0; }
}

void RETRO_CALLCONV inputPoll() {}

int16_t RETRO_CALLCONV inputState(unsigned port, unsigned device, unsigned index, unsigned id) {
    if (port >= PORTS) return 0;
    const Pad& p = h->pads[port];
    switch (device & RETRO_DEVICE_MASK) {
        case RETRO_DEVICE_JOYPAD: {
            const uint32_t b = p.buttons.load(std::memory_order_relaxed);
            return id == RETRO_DEVICE_ID_JOYPAD_MASK ? int16_t(b) : id < 16 ? int16_t((b >> id) & 1) : 0;
        }
        case RETRO_DEVICE_ANALOG:
            if (index == RETRO_DEVICE_INDEX_ANALOG_LEFT && id < 2) return p.axes[id].load(std::memory_order_relaxed);
            if (index == RETRO_DEVICE_INDEX_ANALOG_RIGHT && id < 2) return p.axes[2 + id].load(std::memory_order_relaxed);
            if (index == RETRO_DEVICE_INDEX_ANALOG_BUTTON) {
                if (id == RETRO_DEVICE_ID_JOYPAD_L2) return p.axes[4].load(std::memory_order_relaxed);
                if (id == RETRO_DEVICE_ID_JOYPAD_R2) return p.axes[5].load(std::memory_order_relaxed);
                return id < 16 && ((p.buttons.load(std::memory_order_relaxed) >> id) & 1) ? 0x7FFF : 0;
            }
            return 0;
        case RETRO_DEVICE_POINTER: {
            if (port) return 0;
            if (id == RETRO_DEVICE_ID_POINTER_COUNT) return int16_t(std::count_if(std::begin(h->fingers), std::end(h->fingers), [](const Finger& f) { return f.down.load(); }));
            if (index >= FINGERS) return 0;
            const Finger& f = h->fingers[index];
            return id == RETRO_DEVICE_ID_POINTER_X ? f.x.load(std::memory_order_relaxed) : id == RETRO_DEVICE_ID_POINTER_Y ? f.y.load(std::memory_order_relaxed)
                : id == RETRO_DEVICE_ID_POINTER_PRESSED ? f.down.load() : 0;
        }
        default: return 0;
    }
}

// ---- the files ----

/** What a core leaves to its host to keep (most keep their memory cards themselves). Written beside, then moved: a half file never takes the place of a whole one. */
bool writeFile(const std::string& path, const void* data, size_t size) {
    const std::string part = path + ".part";
    FILE* f = fopen(part.c_str(), "wb");
    if (!f) return false;
    const bool ok = fwrite(data, 1, size, f) == size && fflush(f) == 0 && fsync(fileno(f)) == 0;
    fclose(f);
    if (ok && rename(part.c_str(), path.c_str()) == 0) return true;
    unlink(part.c_str());
    return false;
}

/** A cartridge's memory, and the clock that some have beside it: in the file for the first with another ending. */
std::string fileOf(unsigned memory) { return memory == RETRO_MEMORY_RTC ? h->sramPath.substr(0, h->sramPath.rfind('.')) + ".rtc" : h->sramPath; }
constexpr unsigned MEMORIES[] = {RETRO_MEMORY_SAVE_RAM, RETRO_MEMORY_RTC};

void loadSram() {
    for (const unsigned memory : MEMORIES) {
        void* data = h->core.retro_get_memory_data(memory);
        const size_t size = h->core.retro_get_memory_size(memory);
        if (!data || !size) continue;
        if (FILE* f = fopen(fileOf(memory).c_str(), "rb")) {
            const size_t n = fread(data, 1, size, f);
            fclose(f);
            LOGI("save: %zu of %zu bytes read", n, size);
        }
        h->kept[memory].assign(static_cast<uint8_t*>(data), static_cast<uint8_t*>(data) + size);
    }
}

void keepSram() {
    for (const unsigned memory : MEMORIES) {
        void* data = h->core.retro_get_memory_data(memory);
        const size_t size = h->core.retro_get_memory_size(memory);
        auto& kept = h->kept[memory];
        if (!data || !size || (kept.size() == size && !memcmp(kept.data(), data, size))) continue;
        if (writeFile(fileOf(memory), data, size)) kept.assign(static_cast<uint8_t*>(data), static_cast<uint8_t*>(data) + size);
    }
}

constexpr char STATE_MARK[8] = {'A', 'L', 'S', 'T', 'A', 'T', 'E', '1'};

/** @return why it did not work, or empty */
std::string saveState(const std::string& path) {
    const size_t size = h->core.retro_serialize_size();
    if (!size) return "This game can't be saved at this moment.";
    std::vector<uint8_t> data(size);
    if (!h->core.retro_serialize(data.data(), size)) return "This game can't be saved at this moment.";
    const std::string part = path + ".part";
    gzFile f = gzopen(part.c_str(), "wb1");
    if (!f) return "The state could not be written.";
    gzbuffer(f, 1 << 18);
    const uint64_t whole = size;
    bool ok = gzwrite(f, STATE_MARK, 8) == 8 && gzwrite(f, &whole, 8) == 8;
    for (size_t at = 0; ok && at < size; at += 1 << 20) {
        const auto n = unsigned(std::min<size_t>(1 << 20, size - at));
        ok = gzwrite(f, data.data() + at, n) == int(n);
    }
    ok = gzclose(f) == Z_OK && ok;
    if (ok && rename(part.c_str(), path.c_str()) == 0) return "";
    unlink(part.c_str());
    return "The state could not be written. Is the phone's storage full?";
}

std::string loadState(const std::string& path) {
    gzFile f = gzopen(path.c_str(), "rb");
    if (!f) return "There is nothing saved there.";
    gzbuffer(f, 1 << 18);
    char mark[8];
    uint64_t size = 0;
    bool ok = gzread(f, mark, 8) == 8 && !memcmp(mark, STATE_MARK, 8) && gzread(f, &size, 8) == 8 && size > 0 && size < (1ull << 30);
    std::vector<uint8_t> data(ok ? size : 0);
    for (size_t at = 0; ok && at < size; at += 1 << 20) {
        const auto n = unsigned(std::min<size_t>(1 << 20, size - at));
        ok = gzread(f, data.data() + at, n) == int(n);
    }
    gzclose(f);
    if (!ok) return "This saved state is damaged.";
    if (!h->core.retro_unserialize(data.data(), size)) return "The game does not take this state. It may be from an older version of Allulator.";
    h->once = true;
    return "";
}

// ---- the loop ----

bool loadCore(std::string& why) {
    Core& c = h->core;
    c.library = dlopen(h->corePath.c_str(), RTLD_NOW | RTLD_LOCAL);
    if (!c.library) {
        why = std::string("The console's system could not be loaded: ") + dlerror();
        return false;
    }
#define LOAD(name) c.name = reinterpret_cast<decltype(c.name)>(dlsym(c.library, #name)); if (!c.name) { why = "The console's system has no " #name; return false; }
    CORE_FUNCTIONS(LOAD)
#undef LOAD
    c.retro_set_environment(environment);
    c.retro_set_video_refresh(video);
    c.retro_set_audio_sample(audioSample);
    c.retro_set_audio_sample_batch(audioBatch);
    c.retro_set_input_poll(inputPoll);
    c.retro_set_input_state(inputState);
    c.retro_init();
    retro_system_info info{};
    c.retro_get_system_info(&info);
    LOGI("core: %s %s", info.library_name, info.library_version);
    return true;
}

/** Another GPU driver than the phone's, opened as the Switch 2 engine opens its own (libnxadreno.so: adrenotools). Null: the phone's own. */
void* openDriver() {
    if (h->driverName.empty()) return nullptr;
    void* tools = dlopen("libnxadreno.so", RTLD_NOW | RTLD_LOCAL);
    using Open = void* (*)(int, int, const char*, const char*, const char*, const char*, const char*, void**);
    auto open = tools ? reinterpret_cast<Open>(dlsym(tools, "adrenotools_open_libvulkan")) : nullptr;
    constexpr int CUSTOM = 1;   // ADRENOTOOLS_DRIVER_CUSTOM
    const std::string dir = h->driverDir + "/", hooks = h->hookDir + "/";
    void* driver = open ? open(RTLD_NOW, CUSTOM, nullptr, hooks.c_str(), dir.c_str(), h->driverName.c_str(), nullptr, nullptr) : nullptr;
    if (!driver) {
        LOGW("gpu: the driver %s could not be opened, the phone's own is used", h->driverName.c_str());
        tell(h->onMessage, "The chosen GPU driver does not work here. The phone's own is used.");
    }
    return driver;
}

/** The game's file in memory, for a core that wants no path. It stays until the end: some read on in it. */
bool readGame(retro_game_info& game) {
    const int file = open(h->gamePath.c_str(), O_RDONLY | O_CLOEXEC);
    struct stat about{};
    if (file < 0 || fstat(file, &about) != 0 || about.st_size <= 0) { if (file >= 0) close(file); return false; }
    void* data = mmap(nullptr, size_t(about.st_size), PROT_READ | PROT_WRITE, MAP_PRIVATE, file, 0);   // what a core writes into it never gets to the file
    close(file);
    if (data == MAP_FAILED) return false;
    game.data = data;
    game.size = size_t(about.st_size);
    return true;
}

bool startGame(std::string& why) {
    if (!h->gpu.load(openDriver())) { why = h->gpu.error(); return false; }
    if (!loadCore(why)) return false;
    retro_game_info game{};
    game.path = h->gamePath.c_str();
    retro_system_info about{};
    h->core.retro_get_system_info(&about);
    if (!h->gamePath.empty() && !about.need_fullpath && !readGame(game)) { why = "The game's file could not be read."; return false; }
    if (!h->core.retro_load_game(h->gamePath.empty() ? nullptr : &game)) {
        why = !h->lastMessage.empty() ? h->lastMessage : !h->lastError.empty() ? h->lastError : "The game could not be read.";
        return false;
    }
    h->loaded = true;
    {
        std::lock_guard<std::recursive_mutex> l(h->windowLock);
        h->opened = true;
        retro_system_av_info info{};
        if (h->wantsGles) { h->screen = &h->gles; h->core.retro_get_system_av_info(&info); }
        const bool open = h->wantsGles ? h->gles.open(h->window, h->hw, std::max(info.geometry.max_width, info.geometry.base_width), std::max(info.geometry.max_height, info.geometry.base_height))
            : h->gpu.open(h->window, h->wantsVulkan ? h->negotiation : nullptr);
        if (!open) { why = h->screen->error() + "."; return false; }
    }
    if ((h->wantsVulkan || h->wantsGles) && h->hw.context_reset) h->hw.context_reset();
    retro_system_av_info info{};
    h->core.retro_get_system_av_info(&info);
    takeTiming(info);
    for (const auto& [port, device] : h->devices) h->core.retro_set_controller_port_device(unsigned(port), device);
    loadSram();
    h->sound.start();
    return true;
}

void sleepUntil(int64_t ns) {
    const timespec t{time_t(ns / 1'000'000'000), long(ns % 1'000'000'000)};
    while (clock_nanosleep(CLOCK_MONOTONIC, TIMER_ABSTIME, &t, nullptr) == EINTR) {}
}

void doWork() {
    std::unique_lock<std::mutex> l(h->lock);
    while (!h->work.empty()) {
        auto job = std::move(h->work.front());
        h->work.pop_front();
        l.unlock();
        job();
        l.lock();
    }
}

/** One picture of the console. */
void turn() {
    if (h->frameTime.callback) {
        const int64_t t = now();
        h->frameTime.callback(h->lastFrame && h->speed.load() == 1.f ? (t - h->lastFrame) / 1000 : h->frameTime.reference);
        h->lastFrame = t;
    }
    h->core.retro_run();
}

void rest(bool on) {
    h->motion.rest(on);
    restMicrophones(on);
    h->lastFrame = 0;
}

void run() {
    pthread_setname_np(pthread_self(), "console");
    setpriority(PRIO_PROCESS, 0, -10);
    std::string why;
    if (!startGame(why)) {
        LOGE("start: %s", why.c_str());
        if (h->loaded) h->core.retro_unload_game();
        tell(h->onFailed, why);
        return;
    }
    tell(h->onReady);

    int64_t next = now(), saved = next;
    bool sounded = true;
    while (!h->quit) {
        doWork();
        if (h->quit) break;
        const bool still = h->paused || !h->screen->hasWindow();
        if (still && h->once && h->screen->hasWindow()) {
            h->once = false;
            turn();
        }
        if (still) {
            if (sounded) { h->sound.stop(); rest(true); keepSram(); sounded = false; }
            if (h->redraw.exchange(false)) { h->screen->again(look()); toldPicture(); }
            std::unique_lock<std::mutex> l(h->lock);
            h->wake.wait_for(l, std::chrono::milliseconds(200), [] { return !h->work.empty() || h->quit || h->redraw || (!h->paused && h->screen->hasWindow()); });
            next = now();
            continue;
        }
        if (!sounded) { rest(false); h->sound.start(); sounded = true; }
        h->once = false;
        h->redraw = false;
        const int64_t began = now();
        turn();
        h->ran++;

        const auto step = int64_t(1e9 / (h->fps * std::max(h->speed.load(), 0.05f)));
        h->pace.picture(now() - began, step);
        next += step;
        const int64_t t = now();
        if (next > t) sleepUntil(next);
        else if (t - next > 4 * step) next = t;   // far behind: it goes on from here, and does not hurry after what is lost
        if (t - saved > 5'000'000'000) { keepSram(); saved = t; }
    }
    LOGI("the game ends");
    h->sound.stop();
    rest(true);
    keepSram();
    h->screen->idle();
    h->core.retro_unload_game();
    if (h->gaveUp) tell(h->onFailed, !h->lastMessage.empty() ? h->lastMessage : !h->lastError.empty() ? h->lastError : "The game ended before its first picture.");
    else tell(h->onEnded);
}

/** Does [job] on the game's thread, between two turns. */
void post(std::function<void()> job) {
    { std::lock_guard<std::mutex> l(h->lock); h->work.push_back(std::move(job)); }
    h->wake.notify_all();
}

/** The same, and waits for its answer. Empty when the game does not answer in time. */
template <typename T> T ask(std::function<T()> job, T otherwise, int ms = 20'000) {
    struct Answer { std::mutex m; std::condition_variable c; bool there = false; T value; };
    auto answer = std::make_shared<Answer>();
    answer->value = otherwise;
    post([answer, job] {
        T v = job();
        std::lock_guard<std::mutex> l(answer->m);
        answer->value = std::move(v);
        answer->there = true;
        answer->c.notify_all();
    });
    std::unique_lock<std::mutex> l(answer->m);
    answer->c.wait_for(l, std::chrono::milliseconds(ms), [&] { return answer->there; });
    return answer->value;
}

void readChoices(JNIEnv* e, jobjectArray pairs) {
    std::map<std::string, std::string> all;
    const jsize n = pairs ? e->GetArrayLength(pairs) : 0;
    for (jsize i = 0; i + 1 < n; i += 2) {
        auto key = static_cast<jstring>(e->GetObjectArrayElement(pairs, i)), value = static_cast<jstring>(e->GetObjectArrayElement(pairs, i + 1));
        all[text(e, key)] = text(e, value);
        e->DeleteLocalRef(key);
        e->DeleteLocalRef(value);
    }
    std::lock_guard<std::mutex> l(h->optionLock);
    // The entries stay where they are: a core may still hold a pointer to one's text.
    for (auto& [key, value] : all) if (auto at = h->options.find(key); at == h->options.end()) h->options.emplace(key, value); else if (at->second != value) at->second = value;
}

}  // namespace
}  // namespace retro

using namespace retro;

#define JNI(type, name) extern "C" JNIEXPORT type JNICALL Java_com_allulator_retro_ConsoleHost_##name

/** @param paths core, game, system folder, save folder, the file for the core's own save memory, driver folder, driver file, the app's library folder, the log */
JNI(void, nativeStart)(JNIEnv* e, jobject, jobject listener, jobjectArray paths, jobjectArray options, jintArray devices, jobject surface) {
    if (h) return;
    h = new Host;
    e->GetJavaVM(&h->vm);
    h->listener = e->NewGlobalRef(listener);
    jclass c = e->GetObjectClass(listener);
    h->onReady = e->GetMethodID(c, "ready", "()V");
    h->onFailed = e->GetMethodID(c, "failed", "([B)V");
    h->onEnded = e->GetMethodID(c, "ended", "()V");
    h->onMessage = e->GetMethodID(c, "message", "([B)V");
    h->onRumble = e->GetMethodID(c, "rumble", "(III)V");
    h->onPicture = e->GetMethodID(c, "picture", "(FFFF)V");
    h->onMicrophone = e->GetMethodID(c, "microphone", "()V");
    std::string log;
    std::string* const to[] = {&h->corePath, &h->gamePath, &h->systemDir, &h->saveDir, &h->sramPath, &h->driverDir, &h->driverName, &h->hookDir, &log};
    for (jsize i = 0; i < 9 && i < e->GetArrayLength(paths); i++) *to[i] = text(e, static_cast<jstring>(e->GetObjectArrayElement(paths, i)));
    openLog(log);
    readChoices(e, options);
    if (devices) {
        const jsize n = e->GetArrayLength(devices);
        std::vector<jint> kinds(static_cast<size_t>(n));
        e->GetIntArrayRegion(devices, 0, n, kinds.data());
        for (jsize i = 0; i < n; i++) if (kinds[size_t(i)] >= 0) h->devices[i] = unsigned(kinds[size_t(i)]);
    }
    h->window = surface ? ANativeWindow_fromSurface(e, surface) : nullptr;
    std::thread(speaker).detach();
    // Some cores need far more room on their stack than the megabyte a thread has here by itself
    pthread_attr_t room;
    pthread_attr_init(&room);
    pthread_attr_setstacksize(&room, 16 << 20);
    pthread_attr_setdetachstate(&room, PTHREAD_CREATE_DETACHED);
    pthread_t thread;
    if (pthread_create(&thread, &room, [](void*) -> void* { run(); return nullptr; }, nullptr) != 0) tell(h->onFailed, "Android gave the game no thread.");
    pthread_attr_destroy(&room);
}

void putWindow(ANativeWindow* w) {
    std::lock_guard<std::recursive_mutex> l(h->windowLock);
    if (h->window) ANativeWindow_release(h->window);
    h->window = w;
    if (w) ANativeWindow_setFrameRate(w, float(h->fps), ANATIVEWINDOW_FRAME_RATE_COMPATIBILITY_FIXED_SOURCE);
}

/** The window's surface, or null while it is away. Waits until the game no longer draws to the old one. */
JNI(void, nativeSurface)(JNIEnv* e, jobject, jobject surface) {
    if (!h) return;
    ANativeWindow* w = surface ? ANativeWindow_fromSurface(e, surface) : nullptr;
    {
        std::lock_guard<std::recursive_mutex> l(h->windowLock);
        if (!h->opened) { putWindow(w); return; }
    }
    ask<bool>([w] {
        h->screen->window(w);
        putWindow(w);
        h->redraw = true;
        return true;
    }, false, 5'000);
}

JNI(void, nativePause)(JNIEnv*, jobject, jboolean on) {
    if (!h) return;
    h->paused = on;
    h->wake.notify_all();
}

JNI(void, nativeSpeed)(JNIEnv*, jobject, jfloat speed) { if (h) h->speed = speed; }
JNI(void, nativeReset)(JNIEnv*, jobject) { if (h) post([] { h->core.retro_reset(); }); }

/** The cheat codes that count from now on, in the place of the ones before. */
JNI(void, nativeCheats)(JNIEnv* e, jobject, jobjectArray codes) {
    if (!h) return;
    std::vector<std::string> all;
    for (jsize i = 0; codes && i < e->GetArrayLength(codes); i++) {
        auto code = static_cast<jstring>(e->GetObjectArrayElement(codes, i));
        all.push_back(text(e, code));
        e->DeleteLocalRef(code);
    }
    post([all] {
        h->core.retro_cheat_reset();
        for (size_t i = 0; i < all.size(); i++) h->core.retro_cheat_set(unsigned(i), true, all[i].c_str());
    });
}

/** Ends the game: the core writes what it keeps, then the listener's ended() is called. */
JNI(void, nativeQuit)(JNIEnv*, jobject) {
    if (!h) return;
    h->quit = true;
    h->wake.notify_all();
}

JNI(void, nativePad)(JNIEnv*, jobject, jint port, jint buttons, jint lx, jint ly, jint rx, jint ry, jint l2, jint r2) {
    if (!h || port < 0 || port >= PORTS) return;
    Pad& p = h->pads[port];
    p.buttons.store(uint32_t(buttons), std::memory_order_relaxed);
    const jint axes[] = {lx, ly, rx, ry, l2, r2};
    for (int i = 0; i < 6; i++) p.axes[i].store(int16_t(std::clamp(axes[i], -0x7FFF, 0x7FFF)), std::memory_order_relaxed);
}

/** A finger on the picture: from -32767 at its left and top to 32767 at its right and bottom. */
JNI(void, nativeTouch)(JNIEnv*, jobject, jint finger, jint x, jint y, jboolean down) {
    if (!h || finger < 0 || finger >= FINGERS) return;
    Finger& f = h->fingers[finger];
    f.x.store(int16_t(std::clamp(x, -0x7FFF, 0x7FFF)), std::memory_order_relaxed);
    f.y.store(int16_t(std::clamp(y, -0x7FFF, 0x7FFF)), std::memory_order_relaxed);
    f.down.store(down);
}

/** How the screen is turned, as Android numbers it. */
JNI(void, nativeTurned)(JNIEnv*, jobject, jint quarters) { if (h) h->motion.turned(quarters); }

JNI(void, nativeOptions)(JNIEnv* e, jobject, jobjectArray pairs) {
    if (!h) return;
    readChoices(e, pairs);
    h->optionsChanged = true;
}

JNI(void, nativeLook)(JNIEnv*, jobject, jint filter, jfloat aspect, jboolean whole, jfloat x, jfloat y, jint lines) {
    if (!h) return;
    { std::lock_guard<std::mutex> l(h->lookLock); h->look = {filter, aspect, bool(whole), x, y, lines}; }
    h->redraw = true;
    h->wake.notify_all();
}

JNI(void, nativeSound)(JNIEnv*, jobject, jfloat volume, jint latency) {
    if (!h) return;
    h->sound.volume(volume);
    post([latency] { h->sound.latency(latency); });
}

JNI(jstring, nativeSaveState)(JNIEnv* e, jobject, jstring path) {
    const std::string to = text(e, path);
    return e->NewStringUTF(h ? ask<std::string>([to] { return saveState(to); }, "The game does not answer.").c_str() : "No game runs.");
}

JNI(jstring, nativeLoadState)(JNIEnv* e, jobject, jstring path) {
    const std::string from = text(e, path);
    return e->NewStringUTF(h ? ask<std::string>([from] { return loadState(from); }, "The game does not answer.").c_str() : "No game runs.");
}

/** Pictures the game drew, and turns it ran, since this was last asked. */
JNI(jlong, nativeCounts)(JNIEnv*, jobject) { return h ? jlong(h->shown.exchange(0)) << 32 | jlong(h->ran.exchange(0)) : 0; }
JNI(jdouble, nativeRate)(JNIEnv*, jobject) { return h ? h->fps : 60; }
JNI(jint, nativeSoundGaps)(JNIEnv*, jobject) { return h ? h->sound.missed() : 0; }
JNI(jstring, nativeGpu)(JNIEnv* e, jobject) { return e->NewStringUTF(h ? h->screen->name().c_str() : ""); }

/** The disc in the drive (from 0) and how many there are: "at|count". Empty when the console has no drive. */
JNI(jstring, nativeDiscs)(JNIEnv* e, jobject) {
    const std::string s = h ? ask<std::string>([]() -> std::string {
        if (!h->hasDisk || !h->disk.get_num_images) return "";
        return std::to_string(h->disk.get_image_index()) + "|" + std::to_string(h->disk.get_num_images());
    }, "", 2'000) : "";
    return e->NewStringUTF(s.c_str());
}

JNI(jboolean, nativeDisc)(JNIEnv*, jobject, jint index) {
    return h && ask<bool>([index] {
        if (!h->hasDisk) return false;
        const bool open = h->disk.set_eject_state(true);
        const bool put = h->disk.set_image_index(unsigned(index));
        return h->disk.set_eject_state(false) && open && put;
    }, false, 5'000);
}

/** What the core calls its settings, with their usual values: "key=value" lines. For the test that compares them with ours. */
JNI(jstring, nativeDefaults)(JNIEnv* e, jobject) {
    std::string all;
    if (h) {
        std::lock_guard<std::mutex> l(h->optionLock);
        for (const auto& [key, value] : h->defaults) all += key + "=" + value + "\n";
    }
    return e->NewStringUTF(all.c_str());
}
