// Allulator's stand-in, see ../CMakeLists.txt: saves with a real console's encryption are neither read nor written.
#pragma once

#include <cstdint>
#include <functional>
#include <ostream>
#include <string>

using PfsProgressCallback = std::function<void(uint64_t, uint64_t, const std::string &)>;

template <typename Path>
int decrypt_savedata(const Path &, const Path &, const PfsProgressCallback &, std::ostream &log) {
    log << "Encrypted save data is not supported here\n";
    return -1;
}

template <typename Path>
int encrypt_savedata(const Path &, const Path &, const PfsProgressCallback &, std::ostream &log) {
    log << "Encrypted save data is not supported here\n";
    return -1;
}
