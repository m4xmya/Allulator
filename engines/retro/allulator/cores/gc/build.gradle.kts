// :core-gc, the GameCube core (Dolphin) as one library, libgccore.so (vendored in engines/retro/dolphin, pins in engines/VENDOR.lock).
// A module of its own: Gradle builds one CMake project for each, and a core that did not change is not built again.

plugins { alias(libs.plugins.android.library) }

val source: File = projectDir.resolve("../../../dolphin").canonicalFile

android {
    namespace = "com.allulator.retro.gc"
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
                    "-DLIBRETRO=ON", "-DENABLE_LTO=OFF",
                    "-DCMAKE_DISABLE_FIND_PACKAGE_Git=ON", "-DDOLPHIN_WC_REVISION=5bd5ebed8074283a58ea0af1f9b0de376086382d", "-DDOLPHIN_WC_DESCRIBE=2609.2", "-DDOLPHIN_WC_BRANCH=master",
                    "-DCMAKE_PROJECT_INCLUDE=${file("../name.cmake").invariantSeparatorsPath}", "-DCORE_EXPORTS=${file("../exports.map").invariantSeparatorsPath}",
                    "-DCORE_PROJECT=dolphin-emu", "-DCORE_TARGET=dolphin_libretro", "-DCORE_LIBRARY=gccore",
                )
                targets += "dolphin_libretro"
            }
        }
    }

    externalNativeBuild {
        cmake {
            path = source.resolve("CMakeLists.txt")
            version = "3.22.1"
            // a short path: the names below it are long, and Windows ends them at 260 letters
            buildStagingDirectory = rootProject.file("build/cxx/gc")
        }
    }
}
