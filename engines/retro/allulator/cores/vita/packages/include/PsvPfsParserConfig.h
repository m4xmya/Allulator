#pragma once
#include <cstdint>
#include <functional>
#include <string>

#include "F00DKeyEncryptorFactory.h"

using PfsProgressCallback = std::function<void(std::uint64_t processed, std::uint64_t total, const std::string &path)>;

/** @return below 0: the package could not be read */
inline int execute(std::string &, std::string &, std::string &, F00DEncryptorTypes, std::string &, PfsProgressCallback = nullptr) { return -1; }
