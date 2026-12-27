// :engine-retro, the consoles: PlayStation, PlayStation 2, PSP, PS Vita, Nintendo 64, DS, 3DS, GameCube and Game Boy. Their emulators are one
// library each (cores/, built from the vendored trees beside this folder), all but the PS Vita's as libretro cores. Everything around them is here and the same for all: the host that
// runs a libretro core (host/), the library, settings, saves, controls and the window (src/).

import com.android.build.api.variant.LibraryAndroidComponentsExtension
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.kotlin.android)
}

android {
    namespace = "com.allulator.retro"
    compileSdk = 36
    ndkVersion = "28.2.13676358"

    defaultConfig {
        minSdk = 33
        ndk { abiFilters += "arm64-v8a" }
        externalNativeBuild {
            cmake {
                arguments += listOf("-DCMAKE_BUILD_TYPE=Release", "-DANDROID_STL=c++_static")
                targets += "alretro"
            }
        }
    }

    externalNativeBuild {
        cmake {
            path = file("host/CMakeLists.txt")
            version = "3.22.1"
        }
    }

    testOptions { unitTests.isIncludeAndroidResources = true }
    sourceSets["test"].java.srcDir("../../../core/src/testLinks")

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

kotlin {
    compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) }
}

dependencies {
    implementation(project(":core"))
    implementation(project(":ui"))
    implementation(libs.androidx.core.ktx)
    runtimeOnly(project(":core-ps1"))
    runtimeOnly(project(":core-ps2"))
    runtimeOnly(project(":core-psp"))
    runtimeOnly(project(":core-n64"))
    runtimeOnly(project(":core-ds"))
    runtimeOnly(project(":core-3ds"))
    runtimeOnly(project(":core-gc"))
    runtimeOnly(project(":core-gb"))
    implementation(project(":core-vita"))   // it brings its own window
    testImplementation(libs.junit)
    testImplementation(libs.robolectric)
}

/** What a core reads from its system folder, as one file: assets/retro/system_<console>.zip. ConsoleBridge.setUp unpacks it. */
abstract class CoreFiles : DefaultTask() {
    /** "console|folder in the archive|folder here": the files below the last one go below the one before. */
    @get:Input abstract val folders: ListProperty<String>
    @get:InputFiles @get:PathSensitive(PathSensitivity.RELATIVE) abstract val files: ConfigurableFileCollection
    @get:Internal abstract val root: DirectoryProperty
    @get:OutputDirectory abstract val outputDir: DirectoryProperty

    @TaskAction
    fun run() {
        val out = outputDir.get().asFile.resolve("retro").apply { deleteRecursively(); mkdirs() }
        for ((console, all) in folders.get().map { it.split("|") }.groupBy { it[0] }) {
            ZipOutputStream(out.resolve("system_$console.zip").outputStream().buffered()).use { z ->
                z.setLevel(9)
                for ((_, to, from) in all) {
                    val dir = root.get().asFile.resolve(from)
                    for (f in dir.walkTopDown().filter { it.isFile }.sortedBy { it.path }) {
                        z.putNextEntry(ZipEntry("$to/${f.relativeTo(dir).invariantSeparatorsPath}").apply { time = 0 })   // the same archive from the same files
                        f.inputStream().use { it.copyTo(z) }
                    }
                }
            }
        }
    }
}

val coreFiles = tasks.register<CoreFiles>("coreFiles") {
    val retro = projectDir.parentFile
    folders.set(listOf("ps2|pcsx2/resources|armsx2/bin/resources", "ps2|pcsx2/resources|armsx2/bin/resources-overlay", "psp|PPSSPP|ppsspp/assets",
        "gc|dolphin-emu/Sys|dolphin/Data/Sys"))
    root.set(retro)
    files.from(folders.get().map { retro.resolve(it.split("|")[2]) })
    outputDir.set(layout.buildDirectory.dir("generated/coreFiles"))
}

extensions.getByType(LibraryAndroidComponentsExtension::class.java).onVariants { variant ->
    variant.sources.assets?.addGeneratedSourceDirectory(coreFiles, CoreFiles::outputDir)
}
