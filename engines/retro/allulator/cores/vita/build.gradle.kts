// :core-vita, the PS Vita core (Vita3K) as one library, libvitacore.so (vendored in engines/retro/vita3k, pins in engines/VENDOR.lock).
//
// It is no libretro core: it brings its own window (SDL's) and Java classes that it calls by their names, so this module has those too.
// What Allulator adds to it is native/allulator.cpp, and com.allulator.vita and org.vita3k.emulator.Emulator below src/.
//
// OpenSSL, curl and zlib are made once before, by libs.py: python3 engines/retro/allulator/cores/vita/libs.py build/vita-libs --ndk <NDK 30>

import com.android.build.api.variant.LibraryAndroidComponentsExtension

plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.kotlin.android)
}

val source: File = projectDir.resolve("../../../vita3k").canonicalFile

android {
    namespace = "com.allulator.vita"
    compileSdk = 36
    ndkVersion = "30.0.16248370"   // the one its makers use: its code needs the C++23 library of it

    defaultConfig {
        minSdk = 33
        ndk { abiFilters += "arm64-v8a" }
        externalNativeBuild {
            cmake {
                // Release also in a debug build: a console at -O0 is a slide show.
                arguments += listOf("-DCMAKE_BUILD_TYPE=Release", "-DANDROID_STL=c++_static", "-DCMAKE_C_FLAGS=-g0", "-DCMAKE_CXX_FLAGS=-g0",
                    "-DVITA_LIBS=${rootProject.file("build/vita-libs/arm64-android").invariantSeparatorsPath}")
                targets += "vita3k"
            }
        }
    }

    sourceSets["main"].java.srcDirs("src/main/java", source.resolve("external/sdl/android-project/app/src/main/java"), source.resolve("android/app/src/main/java"))

    externalNativeBuild {
        cmake {
            path = source.resolve("CMakeLists.txt")
            version = "3.22.1"
            // a short path: the names below it are long, and Windows ends them at 260 letters
            buildStagingDirectory = rootProject.file("build/cxx/vita")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    lint { checkReleaseBuilds = false }   // SDL's own Java
}

kotlin {
    compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) }
}

dependencies {
    implementation(libs.androidx.core.ktx)   // the annotations in the core's Java side
}

/** What the core reads from the app's assets while it runs: assets/vita (vita3k/app/src/app_init.cpp). */
abstract class VitaAssets : DefaultTask() {
    @get:Internal abstract val source: DirectoryProperty
    @get:InputFiles @get:PathSensitive(PathSensitivity.RELATIVE) abstract val files: ConfigurableFileCollection
    @get:OutputDirectory abstract val outputDir: DirectoryProperty

    @TaskAction
    fun run() {
        val out = outputDir.get().asFile.apply { deleteRecursively(); mkdirs() }
        for (f in files.files.sortedBy { it.path }) f.copyTo(out.resolve("vita").resolve(f.relativeTo(source.get().asFile)))
    }
}

val vitaAssets = tasks.register<VitaAssets>("vitaAssets") {
    source.set(projectDir.resolve("../../../vita3k/vita3k").canonicalFile)
    files.from(source.map { it.dir("shaders-builtin").asFileTree }, source.map { it.dir("icons").asFileTree.matching { include("*.png") } })
    outputDir.set(layout.buildDirectory.dir("generated/vitaAssets"))
}

extensions.getByType(LibraryAndroidComponentsExtension::class.java).onVariants { variant ->
    variant.sources.assets?.addGeneratedSourceDirectory(vitaAssets, VitaAssets::outputDir)
}
