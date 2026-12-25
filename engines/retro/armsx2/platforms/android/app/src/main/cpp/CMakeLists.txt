# Allulator's build of the PS2 core: ARMSX2's libretro core (pcsx2-libretro), made with the Android modules and libraries of its
# own Android app. Upstream's file in this place builds that app's JNI library; this one replaces it (engines/PATCHES.md).
cmake_minimum_required(VERSION 3.16...3.25)

cmake_policy(SET CMP0069 NEW)
set(CMAKE_POLICY_DEFAULT_CMP0069 NEW)

project(AllulatorPs2 C CXX)

get_filename_component(ARMSX2_ROOT "${CMAKE_CURRENT_SOURCE_DIR}/../../../../../.." ABSOLUTE)
set(CMAKE_MODULE_PATH "${CMAKE_CURRENT_SOURCE_DIR}/cmake")

set(ENABLE_QT_UI OFF CACHE BOOL "" FORCE)
set(ENABLE_TESTS OFF CACHE BOOL "" FORCE)
# The host opens the Vulkan driver (also a custom one) and hands its instance to the core, and it plays the sound.
set(ARMSX2_USE_ADRENOTOOLS OFF CACHE BOOL "" FORCE)
set(ARMSX2_USE_OBOE OFF CACHE BOOL "" FORCE)
set(ARMSX2_USE_BUNDLED_SHADERC ON CACHE BOOL "" FORCE)
set(ENABLE_LIBRETRO ON CACHE BOOL "" FORCE)
set(TOP_CMAKE_WAS_SOURCED TRUE)

include(Pcsx2Utils)
check_no_parenthesis_in_path()
detect_operating_system()
detect_compiler()

include(BuildParameters)
# upstream sets this in its root cmake/BuildParameters.cmake only
list(APPEND PCSX2_DEFS ENABLE_LIBRETRO)
include(SearchForStuff)

# The version that is vendored, not a tag of Allulator's (get_git_version_info() asks git).
set(PCSX2_GIT_TAG "3.0.6")
set(PCSX2_GIT_REV "3.0.6")
set(PCSX2_GIT_HASH "70413bf911e59142b5f8c7eeac3f0373c078f3fd")
set(PCSX2_GIT_DATE "")
write_svnrev_h()

add_subdirectory("${ARMSX2_ROOT}/common" "${CMAKE_BINARY_DIR}/common")
add_subdirectory("${ARMSX2_ROOT}/3rdparty/libretro" "${CMAKE_BINARY_DIR}/3rdparty/libretro")
add_subdirectory("${ARMSX2_ROOT}/pcsx2" "${CMAKE_BINARY_DIR}/pcsx2")

add_library(ps2core SHARED "${ARMSX2_ROOT}/pcsx2-libretro/Main.cpp")
set_target_properties(ps2core PROPERTIES POSITION_INDEPENDENT_CODE ON)
target_include_directories(ps2core PRIVATE "${CMAKE_BINARY_DIR}/common/include" "${ARMSX2_ROOT}/pcsx2" "${ARMSX2_ROOT}/pcsx2-libretro")
target_link_libraries(ps2core PRIVATE PCSX2 PCSX2_FLAGS common libretro-headers imgui libzip::zip SDL3::SDL3 shaderc vixl Zstd::Zstd
	android EGL GLESv2 log)
# Only the retro_* functions are seen from outside, and a missing function is an error here and not on the phone.
target_link_options(ps2core PRIVATE "-Wl,--version-script=${ARMSX2_ROOT}/pcsx2-libretro/link.T" "-Wl,-z,defs" "-Wl,-z,max-page-size=16384")
set_property(TARGET ps2core APPEND PROPERTY LINK_DEPENDS "${ARMSX2_ROOT}/pcsx2-libretro/link.T")
