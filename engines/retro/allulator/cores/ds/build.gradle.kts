// :core-ds, the Nintendo DS core (melonDS, through melonDS DS) as one library, libdscore.so (vendored in engines/retro/melonds-ds, pins in engines/VENDOR.lock).
// A module of its own: Gradle builds one CMake project for each, and a core that did not change is not built again.
// What its CMake would fetch while it is configured is vendored too, in melonds-ds/deps.

plugins { alias(libs.plugins.android.library) }

val source: File = projectDir.resolve("../../../melonds-ds").canonicalFile
val deps: File = source.resolve("deps")

android {
    namespace = "com.allulator.retro.ds"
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
                    "-DFETCHCONTENT_FULLY_DISCONNECTED=ON", "-DCMAKE_MODULE_PATH=${deps.resolve("melonds/cmake").invariantSeparatorsPath};${deps.resolve("embed-binaries/cmake").invariantSeparatorsPath}",
                    *deps.list().orEmpty().map { "-DFETCHCONTENT_SOURCE_DIR_${it.uppercase()}=${deps.resolve(it).invariantSeparatorsPath}" }.toTypedArray(),
                    "-DCMAKE_PROJECT_INCLUDE=${file("../name.cmake").invariantSeparatorsPath}", "-DCORE_EXPORTS=${file("../exports.map").invariantSeparatorsPath}",
                    "-DCORE_PROJECT=melonDS DS", "-DCORE_TARGET=melondsds_libretro", "-DCORE_LIBRARY=dscore",
                )
                targets += "melondsds_libretro"
            }
        }
    }

    externalNativeBuild {
        cmake {
            path = source.resolve("CMakeLists.txt")
            version = "3.22.1"
            // a short path: the names below it are long, and Windows ends them at 260 letters
            buildStagingDirectory = rootProject.file("build/cxx/ds")
        }
    }
}
