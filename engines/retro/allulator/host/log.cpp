#include "log.h"

#include <time.h>

#include <cstdarg>
#include <cstdio>
#include <mutex>
#include <vector>

namespace retro {
namespace {
std::mutex lock;
FILE* file = nullptr;
long written = 0;
constexpr long MOST = 2 << 20;   // a core that repeats itself does not fill the phone
}

void openLog(const std::string& path) {
    std::lock_guard<std::mutex> l(lock);
    if (file || path.empty()) return;
    file = fopen(path.c_str(), "w");
    if (file) setvbuf(file, nullptr, _IOLBF, 4096);   // the last line before an error counts most
}

void writeLog(int level, const char* tag, const char* line) {
    __android_log_write(level, tag, line);
    if (level < ANDROID_LOG_INFO) return;
    std::lock_guard<std::mutex> l(lock);
    if (!file || written > MOST) return;
    timespec t{};
    clock_gettime(CLOCK_REALTIME, &t);
    tm local{};
    localtime_r(&t.tv_sec, &local);
    const char mark = level >= ANDROID_LOG_ERROR ? 'E' : level == ANDROID_LOG_WARN ? 'W' : 'I';
    const int n = fprintf(file, "%02d:%02d:%02d.%03ld %c %s: %s\n", local.tm_hour, local.tm_min, local.tm_sec, t.tv_nsec / 1'000'000, mark, tag, line);
    if (n > 0) written += n;
}

void note(int level, const char* format, ...) {
    char line[2048];
    va_list list;
    va_start(list, format);
    vsnprintf(line, sizeof(line), format, list);
    va_end(list);
    writeLog(level, "AL_RETRO", line);
}

std::string text(JNIEnv* e, jstring s) {
    if (!s) return "";
    const jsize n = e->GetStringLength(s);
    std::vector<jchar> units(static_cast<size_t>(n));
    e->GetStringRegion(s, 0, n, units.data());
    std::string out;
    out.reserve(size_t(n));
    for (size_t i = 0; i < units.size(); i++) {
        uint32_t c = units[i];
        if (c >= 0xD800 && c < 0xDC00 && i + 1 < units.size() && units[i + 1] >= 0xDC00 && units[i + 1] < 0xE000) c = 0x10000 + ((c - 0xD800) << 10) + (units[++i] - 0xDC00);
        if (c < 0x80) out += char(c);
        else if (c < 0x800) { out += char(0xC0 | c >> 6); out += char(0x80 | (c & 63)); }
        else if (c < 0x10000) { out += char(0xE0 | c >> 12); out += char(0x80 | (c >> 6 & 63)); out += char(0x80 | (c & 63)); }
        else { out += char(0xF0 | c >> 18); out += char(0x80 | (c >> 12 & 63)); out += char(0x80 | (c >> 6 & 63)); out += char(0x80 | (c & 63)); }
    }
    return out;
}
}
