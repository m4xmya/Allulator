// How the phone is held and moved, and how light it is around it, for the consoles and cartridges that feel it.
#pragma once

#include <atomic>
#include <mutex>
#include <thread>

#include "libretro.h"

struct ALooper;

namespace retro {

class Motion {
public:
    ~Motion();

    /** What the core wants to know from now on, or no more. @return whether the phone has it */
    bool want(retro_sensor_action action);
    /**
     * In the frame of the picture, not of the phone: x to the right, y up, z out of the screen. Acceleration in g, and at rest it points up as
     * Android has it; turning in radians a second, counterclockwise; light in lux.
     */
    float read(unsigned id) const;
    /** How the screen is turned: Android's Surface.ROTATION_*. */
    void turned(int quarters) { turned_ = quarters; }
    /** The sensors rest while the game does. */
    void rest(bool on);

private:
    enum Kind { ACCELEROMETER = 0, GYROSCOPE = 1, LIGHT = 2, KINDS = 3 };
    void run();

    std::mutex lock_;
    std::thread thread_;
    ALooper* looper_ = nullptr;
    std::atomic<bool> wanted_[KINDS]{};
    std::atomic<bool> resting_{false}, quit_{false};
    std::atomic<int> turned_{1};
    std::atomic<float> values_[KINDS][3]{};
};

}  // namespace retro
