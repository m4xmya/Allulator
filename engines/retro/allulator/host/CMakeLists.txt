# The host of the console games: it loads a libretro core and gives it a screen, sound, a controller and its files.
cmake_minimum_required(VERSION 3.22)
project(AllulatorRetro C CXX)
set(CMAKE_CXX_STANDARD 17)
set(CMAKE_CXX_STANDARD_REQUIRED ON)

file(GLOB GLSLC "${ANDROID_NDK}/shader-tools/*/glslc*")
list(GET GLSLC 0 GLSLC)
set(SHADERS "")
foreach(name picture.vert picture.frag)
    string(REPLACE "." "_" symbol ${name})
    set(words "${CMAKE_CURRENT_BINARY_DIR}/${name}.inc")
    set(header "${CMAKE_CURRENT_BINARY_DIR}/${name}.h")
    file(WRITE "${header}" "#pragma once\n#include <cstdint>\nstatic const uint32_t ${symbol}[] =\n#include \"${name}.inc\"\n;\n")
    add_custom_command(OUTPUT "${words}"
        COMMAND "${GLSLC}" -O -mfmt=c "${CMAKE_CURRENT_SOURCE_DIR}/shaders/${name}" -o "${words}"
        DEPENDS "${CMAKE_CURRENT_SOURCE_DIR}/shaders/${name}" "${CMAKE_CURRENT_SOURCE_DIR}/shaders/look.glsl")
    list(APPEND SHADERS "${words}")
endforeach()

# The same picture with OpenGL ES, whose driver takes the shader as text
set_property(DIRECTORY APPEND PROPERTY CMAKE_CONFIGURE_DEPENDS "${CMAKE_CURRENT_SOURCE_DIR}/shaders/look.glsl")
file(READ "${CMAKE_CURRENT_SOURCE_DIR}/shaders/look.glsl" LOOK)
file(WRITE "${CMAKE_CURRENT_BINARY_DIR}/look.glsl.h" "#pragma once\nstatic const char* const look_glsl = R\"look(\n${LOOK})look\";\n")

# The library looks into .chd images with the reader that the PSP core has (the PlayStation core has its own changes in it).
set(BUILD_SHARED_LIBS OFF)
set(CHDR_WANT_TESTS OFF CACHE BOOL "" FORCE)
add_subdirectory("${CMAKE_CURRENT_SOURCE_DIR}/../../ppsspp/ext/libchdr" libchdr EXCLUDE_FROM_ALL)

add_library(alretro SHARED host.cpp screen.cpp gpu.cpp gles.cpp sound.cpp microphone.cpp motion.cpp pace.cpp log.cpp disc.cpp ${SHADERS})
target_include_directories(alretro PRIVATE libretro "${CMAKE_CURRENT_BINARY_DIR}")
target_compile_options(alretro PRIVATE -O2 -Wall -Wextra -Wno-missing-field-initializers -fvisibility=hidden)
target_link_libraries(alretro PRIVATE android nativewindow log aaudio EGL GLESv3 z dl chdr-static)
target_link_options(alretro PRIVATE -Wl,-z,defs -Wl,-z,max-page-size=16384 -Wl,--exclude-libs,ALL -Wl,--gc-sections)
