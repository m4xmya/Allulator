// The phone's microphone, for the consoles that have one.
#pragma once

#include <aaudio/AAudio.h>
#include <atomic>
#include <functional>
#include <mutex>

#include "libretro.h"

/** What libretro calls the core's hold on it. */
struct retro_microphone {
    explicit retro_microphone(unsigned rate) : rate_(rate) {}
    ~retro_microphone();

    unsigned rate() const { return rate_; }
    bool on() const { return on_; }
    /** The game listens, or not. It opens only then: nothing is heard by a game that does not ask. */
    void turn(bool on);
    /** @return how many samples there were. Without a permission, or while the game rests, they are silence. */
    int read(int16_t* samples, size_t count);

private:
    bool open();
    void close();

    const unsigned rate_;
    std::mutex lock_;
    std::atomic<bool> on_{false};
    AAudioStream* stream_ = nullptr;
    int64_t tried_ = 0;
};

namespace retro {
/** @param wanted told each time a game begins to listen */
bool microphones(retro_microphone_interface* to, std::function<void()> wanted);
/** Whether the game rests: then no microphone is open. */
void restMicrophones(bool on);
}
