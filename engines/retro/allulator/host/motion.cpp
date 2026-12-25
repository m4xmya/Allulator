#include "motion.h"

#include <android/looper.h>
#include <android/sensor.h>
#include <pthread.h>

#include <condition_variable>
#include <cstdio>
#include <string>

#include "log.h"

namespace retro {
namespace {

constexpr int TYPES[] = {ASENSOR_TYPE_ACCELEROMETER, ASENSOR_TYPE_GYROSCOPE, ASENSOR_TYPE_LIGHT};
constexpr int EVERY_US = 10'000;

ASensorManager* manager() {
    static ASensorManager* m = [] {
        // The process is called like the app, with a part of its own behind it
        char name[256] = "";
        if (FILE* f = fopen("/proc/self/cmdline", "r")) { if (!fgets(name, sizeof(name), f)) name[0] = 0; fclose(f); }
        return ASensorManager_getInstanceForPackage(std::string(name).substr(0, std::string(name).find(':')).c_str());
    }();
    return m;
}

}  // namespace

Motion::~Motion() {
    quit_ = true;
    if (looper_) ALooper_wake(looper_);
    if (thread_.joinable()) thread_.join();
}

bool Motion::want(retro_sensor_action action) {
    const int kind = action == RETRO_SENSOR_ACCELEROMETER_ENABLE || action == RETRO_SENSOR_ACCELEROMETER_DISABLE ? ACCELEROMETER
        : action == RETRO_SENSOR_GYROSCOPE_ENABLE || action == RETRO_SENSOR_GYROSCOPE_DISABLE ? GYROSCOPE
        : action == RETRO_SENSOR_ILLUMINANCE_ENABLE || action == RETRO_SENSOR_ILLUMINANCE_DISABLE ? LIGHT : KINDS;
    if (kind == KINDS) return false;
    const bool on = action == RETRO_SENSOR_ACCELEROMETER_ENABLE || action == RETRO_SENSOR_GYROSCOPE_ENABLE || action == RETRO_SENSOR_ILLUMINANCE_ENABLE;
    if (on && (!manager() || !ASensorManager_getDefaultSensor(manager(), TYPES[kind]))) return false;
    std::lock_guard<std::mutex> l(lock_);
    if (wanted_[kind].exchange(on) == on) return true;
    LOGI("motion: %s %s", kind == ACCELEROMETER ? "acceleration" : kind == GYROSCOPE ? "turning" : "light", on ? "on" : "off");
    if (on && !thread_.joinable()) thread_ = std::thread([this] { run(); });
    else if (looper_) ALooper_wake(looper_);
    return true;
}

void Motion::rest(bool on) {
    std::lock_guard<std::mutex> l(lock_);
    if (resting_.exchange(on) != on && looper_) ALooper_wake(looper_);
}

void Motion::run() {
    pthread_setname_np(pthread_self(), "motion");
    ALooper* looper = ALooper_prepare(0);
    ASensorEventQueue* queue = ASensorManager_createEventQueue(manager(), looper, ALOOPER_POLL_CALLBACK + 10, nullptr, nullptr);
    if (!queue) { LOGW("motion: the sensors can't be read"); return; }
    { std::lock_guard<std::mutex> l(lock_); looper_ = looper; }
    bool on[KINDS]{};
    while (!quit_) {
        for (int k = 0; k < KINDS; k++) {
            const bool now = wanted_[k] && !resting_;
            const ASensor* sensor = now != on[k] ? ASensorManager_getDefaultSensor(manager(), TYPES[k]) : nullptr;
            if (!sensor) continue;
            if (!now) ASensorEventQueue_disableSensor(queue, sensor);
            else if (ASensorEventQueue_registerSensor(queue, sensor, std::max(EVERY_US, ASensor_getMinDelay(sensor)), 0) < 0) LOGW("motion: a sensor did not start");
            on[k] = now;
        }
        ALooper_pollOnce(-1, nullptr, nullptr, nullptr);
        ASensorEvent e;
        while (ASensorEventQueue_getEvents(queue, &e, 1) > 0)
            for (int k = 0; k < KINDS; k++) if (e.type == TYPES[k]) for (int i = 0; i < (k == LIGHT ? 1 : 3); i++) values_[k][i].store(e.data[i], std::memory_order_relaxed);
    }
    { std::lock_guard<std::mutex> l(lock_); looper_ = nullptr; }
    ASensorManager_destroyEventQueue(manager(), queue);
}

float Motion::read(unsigned id) const {
    if (id == RETRO_SENSOR_ILLUMINANCE) return values_[LIGHT][0].load(std::memory_order_relaxed);
    if (id > RETRO_SENSOR_GYROSCOPE_Z) return 0;
    const int kind = id >= RETRO_SENSOR_GYROSCOPE_X ? GYROSCOPE : ACCELEROMETER;
    const unsigned axis = id - (kind == GYROSCOPE ? RETRO_SENSOR_GYROSCOPE_X : RETRO_SENSOR_ACCELEROMETER_X);
    const float x = values_[kind][0].load(std::memory_order_relaxed), y = values_[kind][1].load(std::memory_order_relaxed), z = values_[kind][2].load(std::memory_order_relaxed);
    float v = z;
    if (axis < 2) switch (turned_ & 3) {
        case 0: v = axis == 0 ? x : y; break;
        case 1: v = axis == 0 ? -y : x; break;
        case 2: v = axis == 0 ? -x : -y; break;
        default: v = axis == 0 ? y : -x; break;
    }
    return kind == ACCELEROMETER ? v / ASENSOR_STANDARD_GRAVITY : v;
}

}  // namespace retro
