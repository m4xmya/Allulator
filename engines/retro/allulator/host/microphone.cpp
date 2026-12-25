#include "microphone.h"

#include <time.h>

#include <algorithm>
#include <cstring>

#include "log.h"

namespace {

std::atomic<bool> resting{false};
std::function<void()> listens;

int64_t now() {
    timespec t{};
    clock_gettime(CLOCK_MONOTONIC, &t);
    return int64_t(t.tv_sec) * 1'000'000'000 + t.tv_nsec;
}

}  // namespace

retro_microphone::~retro_microphone() { close(); }

void retro_microphone::turn(bool on) {
    std::lock_guard<std::mutex> l(lock_);
    if (on_.exchange(on) == on) return;
    tried_ = 0;
    if (!on) close();
    else if (listens) listens();
}

bool retro_microphone::open() {
    if (stream_) return true;
    // Without the permission it does not open. The person may give it at any time
    if (tried_ && now() - tried_ < 2'000'000'000) return false;
    const bool first = !tried_;
    tried_ = now();
    AAudioStreamBuilder* b = nullptr;
    if (AAudio_createStreamBuilder(&b) != AAUDIO_OK) return false;
    AAudioStreamBuilder_setDirection(b, AAUDIO_DIRECTION_INPUT);
    AAudioStreamBuilder_setFormat(b, AAUDIO_FORMAT_PCM_I16);
    AAudioStreamBuilder_setChannelCount(b, 1);
    AAudioStreamBuilder_setSampleRate(b, int32_t(rate_));
    AAudioStreamBuilder_setInputPreset(b, AAUDIO_INPUT_PRESET_VOICE_RECOGNITION);   // as it is, nothing made quieter or louder
    AAudioStreamBuilder_setPerformanceMode(b, AAUDIO_PERFORMANCE_MODE_LOW_LATENCY);
    aaudio_result_t r = AAudioStreamBuilder_openStream(b, &stream_);
    AAudioStreamBuilder_delete(b);
    if (r == AAUDIO_OK) r = AAudioStream_requestStart(stream_);
    if (r == AAUDIO_OK) { LOGI("microphone: open, %d Hz", AAudioStream_getSampleRate(stream_)); return true; }
    if (first) LOGW("microphone: %s", AAudio_convertResultToText(r));
    close();
    return false;
}

void retro_microphone::close() {
    if (!stream_) return;
    AAudioStream_requestStop(stream_);
    AAudioStream_close(stream_);
    stream_ = nullptr;
}

int retro_microphone::read(int16_t* samples, size_t count) {
    std::lock_guard<std::mutex> l(lock_);
    if (!on_) return -1;
    if (resting) close();
    else if (open()) {
        const aaudio_result_t n = AAudioStream_read(stream_, samples, int32_t(count), 0);
        if (n >= 0) return n;
        close();   // another app took it, or a headset was plugged in: the next turn opens it anew
    }
    memset(samples, 0, count * sizeof(*samples));
    return int(count);
}

namespace retro {

void restMicrophones(bool on) { resting = on; }

bool microphones(retro_microphone_interface* to, std::function<void()> wanted) {
    if (!to || to->interface_version > RETRO_MICROPHONE_INTERFACE_VERSION) return false;
    listens = std::move(wanted);
    to->interface_version = RETRO_MICROPHONE_INTERFACE_VERSION;
    to->open_mic = [](const retro_microphone_params_t* wanted) { return new retro_microphone(wanted && wanted->rate ? wanted->rate : 44100); };
    to->close_mic = [](retro_microphone_t* m) { delete m; };
    to->get_params = [](const retro_microphone_t* m, retro_microphone_params_t* p) { if (!m || !p) return false; p->rate = m->rate(); return true; };
    to->set_mic_state = [](retro_microphone_t* m, bool on) { if (m) m->turn(on); return m != nullptr; };
    to->get_mic_state = [](const retro_microphone_t* m) { return m && m->on(); };
    to->read_mic = [](retro_microphone_t* m, int16_t* samples, size_t count) { return m && samples ? m->read(samples, count) : -1; };
    return true;
}

}  // namespace retro
