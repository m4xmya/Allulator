// A console game's sound: from the core's own rate to the phone's, without gaps when the two clocks differ a little.
#pragma once

#include <aaudio/AAudio.h>
#include <atomic>
#include <cstdint>
#include <vector>

namespace retro {

class Sound {
public:
    Sound();
    ~Sound();

    /** The rate the core makes its sound in. */
    void rate(double hz) { in_ = hz; }
    /** Milliseconds of sound that are kept ready. */
    void latency(int ms) { wanted_ = ms; }
    void volume(float v) { volume_.store(v); }
    void start();
    void stop();

    /** Stereo samples from the core. [speed]: how much faster than usual the game runs; what is too much is left out. */
    void push(const int16_t* samples, size_t frames, float speed);

    int missed() const { return missed_.load(); }

private:
    static constexpr size_t SIZE = 1 << 15;   // frames
    static aaudio_data_callback_result_t fill(AAudioStream* stream, void* self, void* out, int32_t frames);
    static void broken(AAudioStream* stream, void* self, aaudio_result_t error);
    size_t ready() const { return head_.load(std::memory_order_acquire) - tail_.load(std::memory_order_acquire); }

    AAudioStream* stream_ = nullptr;
    std::atomic<bool> lost_{false};
    double in_ = 44100, out_ = 48000;
    int wanted_ = 64;
    std::atomic<float> volume_{1.f};
    std::vector<float> ring_;
    std::atomic<size_t> head_{0}, tail_{0};
    std::atomic<int> missed_{0};
    // the reader's own
    bool waiting_ = true;
    float last_[2]{}, gain_ = 0;
    // the resampler: the last four frames, and the place between the middle two
    float past_[4][2]{};
    double place_ = 0;
    double fill_ = 0;
};

}  // namespace retro
