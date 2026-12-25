// :core-ps2, the PlayStation 2 core (ARMSX2) as one library, libps2core.so (vendored in engines/retro/armsx2, pins in engines/VENDOR.lock).
// A module of its own: Gradle builds one CMake project for each, and a core that did not change is not built again.

plugins { alias(libs.plugins.android.library) }

val source: File = projectDir.resolve("../../../armsx2").canonicalFile

android {
    namespace = "com.allulator.retro.ps2"
    compileSdk = 36
    ndkVersion = "28.2.13676358"

    defaultConfig {
        minSdk = 33
        ndk { abiFilters += "arm64-v8a" }
        externalNativeBuild {
            cmake {
                // Release also in a debug build: a console at -O0 is a slide show.
                arguments += listOf(
                    "-DCMAKE_BUILD_TYPE=Release", "-DANDROID_STL=c++_static", "-DCMAKE_C_FLAGS=-O3 -g0", "-DCMAKE_CXX_FLAGS=-O3 -g0",
                    // its Android app's own release flags
                    "-DANDROID=true", "-DLTO_PCSX2_CORE=ON", "-DUSE_PGO_OPTIMIZE=ON", "-DARMSX2_PGO_PROFILE=${source.resolve("platforms/android/pgo/armsx2.profdata").invariantSeparatorsPath}",
                )
                targets += "ps2core"
            }
        }
    }

    externalNativeBuild {
        cmake {
            path = source.resolve("platforms/android/app/src/main/cpp/CMakeLists.txt")
            version = "3.22.1"
            // a short path: the names below it are long, and Windows ends them at 260 letters
            buildStagingDirectory = rootProject.file("build/cxx/ps2")
        }
    }
}
