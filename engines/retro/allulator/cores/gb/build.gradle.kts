// :core-gb, the core of the Game Boy, Game Boy Color and Game Boy Advance (mGBA) as one library, libgbcore.so (vendored in engines/retro/mgba, pins in engines/VENDOR.lock).
// A module of its own: Gradle builds one CMake project for each, and a core that did not change is not built again.

plugins { alias(libs.plugins.android.library) }

val source: File = projectDir.resolve("../../../mgba").canonicalFile

android {
    namespace = "com.allulator.retro.gb"
    compileSdk = 36
    ndkVersion = "28.2.13676358"

    defaultConfig {
        minSdk = 33
        ndk { abiFilters += "arm64-v8a" }
        externalNativeBuild {
            cmake {
                // Release also in a debug build: a console at -O0 is a slide show.
                arguments += listOf(
                    "-DCMAKE_BUILD_TYPE=Release", "-DANDROID_STL=c++_static", "-DCMAKE_C_FLAGS=-g0", "-DCMAKE_CXX_FLAGS=-g0",
                    "-DBUILD_LIBRETRO=ON", "-DSKIP_LIBRARY=ON", "-DSKIP_GIT=ON", "-DBUILD_LTO=OFF", "-DENABLE_SCRIPTING=OFF", "-DENABLE_DEBUGGERS=OFF",
                    *listOf("QT", "SDL", "GL", "GLES2", "GLES3").map { "-DBUILD_$it=OFF" }.toTypedArray(),
                    *listOf("EPOXY", "FFMPEG", "ZLIB", "MINIZIP", "PNG", "LIBZIP", "SQLITE3", "ELF", "LUA", "JSON_C", "FREETYPE", "LZMA", "EDITLINE", "DISCORD_RPC").map { "-DUSE_$it=OFF" }.toTypedArray(),
                    "-DCMAKE_PROJECT_INCLUDE=${file("../name.cmake").invariantSeparatorsPath}", "-DCORE_EXPORTS=${file("../exports.map").invariantSeparatorsPath}",
                    "-DCORE_PROJECT=mGBA", "-DCORE_TARGET=mgba_libretro", "-DCORE_LIBRARY=gbcore",
                )
                targets += "mgba_libretro"
            }
        }
    }

    externalNativeBuild {
        cmake {
            path = source.resolve("CMakeLists.txt")
            version = "3.22.1"
            // a short path: the names below it are long, and Windows ends them at 260 letters
            buildStagingDirectory = rootProject.file("build/cxx/gb")
        }
    }
}
