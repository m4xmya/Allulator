#include "sound.h"

#include <algorithm>
#include <cmath>
#include <cstring>

#include "log.h"

namespace retro {

Sound::Sound() : ring_(SIZE * 2) {}
Sound::~Sound() { stop(); }

void Sound::start() {
    stop();
    AAudioStreamBuilder* b = nullptr;
    if (AAudio_createStreamBuilder(&b) != AAUDIO_OK) return;
    AAudioStreamBuilder_setFormat(b, AAUDIO_FORMAT_PCM_FLOAT);
    AAudioStreamBuilder_setChannelCount(b, 2);
    AAudioStreamBuilder_setPerformanceMode(b, AAUDIO_PERFORMANCE_MODE_LOW_LATENCY);
    AAudioStreamBuilder_setSharingMode(b, AAUDIO_SHARING_MODE_SHARED);
    AAudioStreamBuilder_setUsage(b, AAUDIO_USAGE_GAME);
    AAudioStreamBuilder_setContentType(b, AAUDIO_CONTENT_TYPE_MUSIC);
    AAudioStreamBuilder_setDataCallback(b, fill, this);
    AAudioStreamBuilder_setErrorCallback(b, broken, this);
    aaudio_result_t r = AAudioStreamBuilder_openStream(b, &stream_);
    AAudioStreamBuilder_delete(b);
    if (r != AAUDIO_OK) {
        LOGW("sound: %s", AAudio_convertResultToText(r));
        stream_ = nullptr;
        return;
    }
    out_ = AAudioStream_getSampleRate(stream_);
    AAudioStream_setBufferSizeInFrames(stream_, AAudioStream_getFramesPerBurst(stream_) * 2);
    head_ = tail_ = 0;
    waiting_ = true;
    fill_ = wanted_ * out_ / 1000;
    lost_ = false;
    r = AAudioStream_requestStart(stream_);
    LOGI("sound: %.0f to %.0f Hz, %d ms, %s", in_, out_, wanted_, AAudio_convertResultToText(r));
}

void Sound::stop() {
    if (!stream_) return;
    AAudioStream_requestStop(stream_);
    AAudioStream_close(stream_);
    stream_ = nullptr;
}

void Sound::push(const int16_t* samples, size_t frames, float speed) {
    if (lost_.exchange(false)) start();   // headphones went in or out
    if (!stream_) return;
    const double target = wanted_ * out_ / 1000;
    const size_t have = ready();
    // The game's clock and the sound's are not the same one. A change of rate too small to hear keeps the distance between them.
    fill_ += (double(have) - fill_) * 0.05;
    const double bend = std::clamp((fill_ - target) / target, -1.0, 1.0) * 0.005;
    const double step = in_ * std::max(speed, 0.1f) / out_ * (1 + bend);
    const size_t most = std::min<size_t>(size_t(target * 3), SIZE - 64);
    size_t head = head_.load(std::memory_order_relaxed);
    size_t room = have < most ? most - have : 0;
    for (size_t i = 0; i < frames; i++) {
        memmove(past_[0], past_[1], sizeof(past_[0]) * 3);
        past_[3][0] = float(samples[i * 2]) / 32768.f;
        past_[3][1] = float(samples[i * 2 + 1]) / 32768.f;
        while (place_ < 1) {
            if (room) {
                const float t = float(place_);
                float* out = &ring_[(head % SIZE) * 2];
                for (int c = 0; c < 2; c++) {
                    const float a = past_[0][c], b = past_[1][c], d = past_[2][c], e = past_[3][c];
                    out[c] = b + 0.5f * t * (d - a + t * (2 * a - 5 * b + 4 * d - e + t * (3 * (b - d) + e - a)));
                }
                head++;
                room--;
            }
            place_ += step;
        }
        place_ -= 1;
    }
    head_.store(head, std::memory_order_release);
}

aaudio_data_callback_result_t Sound::fill(AAudioStream*, void* self, void* data, int32_t frames) {
    auto* s = static_cast<Sound*>(self);
    auto* out = static_cast<float*>(data);
    size_t have = s->ready(), tail = s->tail_.load(std::memory_order_relaxed);
    // After a gap it starts again when there is enough: one gap, and not a crackle.
    if (s->waiting_ && have >= size_t(s->wanted_ * s->out_ / 1000)) s->waiting_ = false;
    const float volume = s->volume_.load();
    for (int32_t i = 0; i < frames; i++) {
        const bool plays = !s->waiting_ && have > 0;
        if (plays) {
            const float* in = &s->ring_[(tail % SIZE) * 2];
            s->last_[0] = in[0];
            s->last_[1] = in[1];
            tail++;
            have--;
        } else if (!s->waiting_) {
            s->waiting_ = true;
            s->missed_++;
        }
        s->gain_ = std::clamp(s->gain_ + (plays ? 0.004f : -0.004f), 0.f, 1.f);
        out[i * 2] = s->last_[0] * s->gain_ * volume;
        out[i * 2 + 1] = s->last_[1] * s->gain_ * volume;
    }
    s->tail_.store(tail, std::memory_order_release);
    return AAUDIO_CALLBACK_RESULT_CONTINUE;
}

void Sound::broken(AAudioStream*, void* self, aaudio_result_t error) {
    LOGW("sound: the output went away (%s)", AAudio_convertResultToText(error));
    static_cast<Sound*>(self)->lost_ = true;
}

}  // namespace retro
