// :core-3ds, the Nintendo 3DS core (Azahar) as one library, lib3dscore.so (vendored in engines/retro/azahar, pins in engines/VENDOR.lock).
// A module of its own: Gradle builds one CMake project for each, and a core that did not change is not built again.

plugins { alias(libs.plugins.android.library) }

val source: File = projectDir.resolve("../../../azahar").canonicalFile

android {
    namespace = "com.allulator.retro.n3ds"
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
                    "-DENABLE_LIBRETRO=ON", "-DENABLE_TESTS=OFF", "-DENABLE_LTO=OFF", "-DCITRA_WARNINGS_AS_ERRORS=OFF", "-DCITRA_USE_PRECOMPILED_HEADERS=OFF",
                    "-DENABLE_BUILTIN_KEYBLOB=OFF",   // Nintendo's keys: not ours to hand out
                    "-DCMAKE_PROJECT_INCLUDE=${file("../name.cmake").invariantSeparatorsPath}", "-DCORE_EXPORTS=${file("../exports.map").invariantSeparatorsPath}",
                    "-DCORE_PROJECT=citra", "-DCORE_TARGET=citra_libretro", "-DCORE_LIBRARY=3dscore",
                )
                targets += "citra_libretro"
            }
        }
    }

    externalNativeBuild {
        cmake {
            path = source.resolve("CMakeLists.txt")
            version = "3.22.1"
            // a short path: the names below it are long, and Windows ends them at 260 letters
            buildStagingDirectory = rootProject.file("build/cxx/3ds")
        }
    }
}
