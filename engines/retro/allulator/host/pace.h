#pragma once
#include "cores.h"

#include <condition_variable>
#include <cstdint>
#include <map>
#include <mutex>
#include <set>
#include <thread>
#include <vector>

struct APerformanceHintSession;

namespace retro {

/**
 * What the phone is told about a running game. Android moves the threads of a game that sleeps between its pictures to small and slow cores; this keeps the busy ones
 * off them, and tells Android with every picture how long it took and how long it may take (its performance hints), so that the clock follows the game and not the other way.
 * The core's threads are its own: which of them work is seen from the time they use.
 */
class Pace {
public:
    ~Pace();
    /** Only the cores: for a core that brings its own window, and does not say how long its pictures take. */
    void start();
    /** The thread that calls it is the game's own. @param target what a picture may take, @param worked what this one took, both in nanoseconds */
    void picture(int64_t worked, int64_t target);

private:
    void watch();
    void look(double seconds);
    void session(const std::set<int>& threads);

    std::mutex lock, sessionLock;
    std::condition_variable wake;
    std::thread watcher;
    bool ends = false;
    int own = 0;
    int64_t target = 0, told = 0;
    uint64_t put = 0;
    std::map<int, long> used;
    std::set<int> hinted;
    APerformanceHintSession* hints = nullptr;
};

}  // namespace retro
