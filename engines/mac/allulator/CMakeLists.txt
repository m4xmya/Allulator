cmake_minimum_required(VERSION 3.22.1)
project(allulator_engine_mac LANGUAGES C CXX)

# Allulator's native build of engines/mac (patch P03).
#
# Machlator builds its APK with tools/build_apk.py, not with Gradle. That script reads the source lists from
# android-app/CMakeLists.txt and adds its own flags, defines and link options around them. So the upstream
# CMakeLists.txt is built here as it is, as a subdirectory, and this file adds what build_apk.py adds. Each step below
# names the part of build_apk.py it copies. The version and the translator's numbers are the upstream file's own work. The
# libraries are the same six: machlator, mlr_vkhook, mlr_lsfg, mlr_fsr4lite, mlr_sqlite3 and mlr_steamhost.

set(MAC_DIR "${CMAKE_CURRENT_SOURCE_DIR}/..")
cmake_path(NORMAL_PATH MAC_DIR)
set(MAC_RUNTIME "${MAC_DIR}/runtime")

# build_apk.py (common_flags, build_lsfg, build_fsr4lite) calls clang with its own flags only: -O2 -DNDEBUG, line
# tables and frame pointers ("the crash handler and the frame-stall sampler walk frame-pointer chains"), the same in
# every build. The NDK's default flags are left out, as there: its -D_FORTIFY_SOURCE=2 turns libc functions into
# overload sets, and the runtime takes their addresses (darwin_crt.cpp: reg("_umask", &umask)). Its -std=gnu++20 is
# -std=c++20 there. A debug build of the app carries the same native code as a release build.
set(CMAKE_C_FLAGS "-gline-tables-only -fno-omit-frame-pointer")
set(CMAKE_CXX_FLAGS "-gline-tables-only -fno-omit-frame-pointer")
foreach(cfg DEBUG RELEASE RELWITHDEBINFO MINSIZEREL)
    set(CMAKE_C_FLAGS_${cfg} "-O2 -DNDEBUG")
    set(CMAKE_CXX_FLAGS_${cfg} "-O2 -DNDEBUG")
endforeach()
set(CMAKE_CXX_EXTENSIONS OFF)

add_subdirectory("${MAC_DIR}/android-app" machlator)

# build_apk.py common_flags: warnings and the lock checks for the three libraries of Machlator's own code. The
# third-party libraries (mlr_lsfg, mlr_fsr4lite) are built with -w upstream.
foreach(t machlator mlr_vkhook mlr_steamhost)
    target_compile_options(${t} PRIVATE -Wall -Wextra -Wno-missing-field-initializers
        -Wthread-safety -D_LIBCPP_ENABLE_THREAD_SAFETY_ANNOTATIONS)
    target_include_directories(${t} PRIVATE "${MAC_RUNTIME}")
endforeach()

# build_fsr4lite(): the shader data goes in through .incbin, which no dependency list names. build_apk.py puts a hash
# of it on the command line. Here the data files are listed as dependencies of the file that includes them instead.
file(GLOB mac_fsr4lite_data LIST_DIRECTORIES false "${MAC_RUNTIME}/third_party/fsr4lite/data/*")
set_source_files_properties("${MAC_RUNTIME}/third_party/fsr4lite/fsr4lite_bridge.c" TARGET_DIRECTORY mlr_fsr4lite
    PROPERTIES OBJECT_DEPENDS "${mac_fsr4lite_data}")
