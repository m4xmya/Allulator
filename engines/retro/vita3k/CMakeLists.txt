# Allulator's build of the PS Vita core: Vita3K's Android library, called libvitacore.so. Upstream's file in this place builds its app for every
# system and takes OpenSSL, curl, zlib and Boost from vcpkg; this one replaces it (engines/PATCHES.md).
#
#   VITA_LIBS      the folder that engines/retro/allulator/cores/vita/libs.py made: OpenSSL, curl and zlib
#   VITA_PACKAGES  what stands in for upstream's external/psvpfstools, when these sources are not in their place in the project. Beside it is
#                  native/, Allulator's own part
cmake_minimum_required(VERSION 3.22)

# No answer from Git: the commits around these sources are Allulator's, and Vita3K makes its version number from them
set(GIT_EXECUTABLE "${CMAKE_COMMAND}")
if(NOT VITA_PACKAGES)
    set(VITA_PACKAGES "${CMAKE_CURRENT_SOURCE_DIR}/../allulator/cores/vita/packages")
endif()
list(APPEND CMAKE_FIND_ROOT_PATH "${VITA_LIBS}")
set(OPENSSL_ROOT_DIR "${VITA_LIBS}")
set(OPENSSL_USE_STATIC_LIBS TRUE)

project(Vita3K C CXX)

include("external/dynarmic/CMakeModules/DetectArchitecture.cmake")

set(CMAKE_CXX_STANDARD 23)
set(CMAKE_CXX_STANDARD_REQUIRED ON)
set(CMAKE_CXX_EXTENSIONS OFF)
set(CMAKE_C_VISIBILITY_PRESET hidden)
set(CMAKE_CXX_VISIBILITY_PRESET hidden)
set(CMAKE_VISIBILITY_INLINES_HIDDEN 1)
set_property(GLOBAL PROPERTY NO_SYSTEM_FROM_IMPORTED ON)
string(APPEND CMAKE_CXX_FLAGS " -Wl,-Bsymbolic -Wno-unused-command-line-argument")
string(APPEND CMAKE_C_FLAGS " -Wl,-Bsymbolic -Wno-unused-command-line-argument")

cmake_policy(SET CMP0069 NEW)
set(CMAKE_POLICY_DEFAULT_CMP0069 NEW)
set(CMAKE_INTERPROCEDURAL_OPTIMIZATION_RELEASE TRUE)
# CMake 3.22 asks for the gold linker here, which the NDK does not have any more
set(CMAKE_C_LINK_OPTIONS_IPO "-fuse-ld=lld")
set(CMAKE_CXX_LINK_OPTIONS_IPO "-fuse-ld=lld")

# Only its headers, the ones that come with Vita3K
macro(get_boost)
    set(Boost_NO_WARN_NEW_VERSIONS 1)
    set(Boost_NO_BOOST_CMAKE ON)
    set(Boost_INCLUDE_DIR "${CMAKE_SOURCE_DIR}/external/boost")
    find_package(Boost 1.82 REQUIRED)
endmacro()
get_boost()

if(CMAKE_HOST_WIN32)
    string(APPEND CMAKE_C_FLAGS " -Xclang -fno-pch-timestamp")
    string(APPEND CMAKE_CXX_FLAGS " -Xclang -fno-pch-timestamp")
endif()

add_subdirectory(external)
add_subdirectory(vita3k)

set_target_properties(vita3k PROPERTIES OUTPUT_NAME vitacore)
target_link_options(vita3k PRIVATE "-Wl,-z,max-page-size=16384" "-Wl,--gc-sections")
