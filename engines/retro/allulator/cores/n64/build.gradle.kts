// :core-n64, the Nintendo 64 core (Mupen64Plus-Next) as one library, libn64core.so (vendored in engines/retro/mupen64plus-next, pins in engines/VENDOR.lock).
// A module of its own: Gradle builds one CMake project for each, and a core that did not change is not built again.
// Its own makefiles are for ndk-build; CMakeLists.txt here lists the same files, without the Angrylion plugin, which has no licence text.

plugins { alias(libs.plugins.android.library) }

android {
    namespace = "com.allulator.retro.n64"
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
                    "-DCORE_VERSION=8623e49",
                    "-DCORE_EXPORTS=${file("../exports.map").invariantSeparatorsPath}",
                )
                targets += "n64core"
            }
        }
    }

    externalNativeBuild {
        cmake {
            path = file("CMakeLists.txt")
            version = "3.22.1"
            // a short path: the names below it are long, and Windows ends them at 260 letters
            buildStagingDirectory = rootProject.file("build/cxx/n64")
        }
    }
}
