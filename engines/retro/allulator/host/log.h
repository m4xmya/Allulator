#pragma once
#include <android/log.h>
#include <jni.h>

#include <string>

namespace retro {
/** The log of this start: a file the person can send when a game closes by itself. Logcat gets the same lines. */
void openLog(const std::string& path);
void writeLog(int level, const char* tag, const char* line);
__attribute__((format(printf, 2, 3))) void note(int level, const char* format, ...);

/** A Java text as real UTF-8. JNI's own function has another form for what is outside the first plane, and no file has such a name. */
std::string text(JNIEnv* e, jstring s);
}
#define LOGI(...) ::retro::note(ANDROID_LOG_INFO, __VA_ARGS__)
#define LOGW(...) ::retro::note(ANDROID_LOG_WARN, __VA_ARGS__)
#define LOGE(...) ::retro::note(ANDROID_LOG_ERROR, __VA_ARGS__)
