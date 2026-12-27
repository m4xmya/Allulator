// :engine-mac, Allulator's build of engines/mac (Machlator) as an Android library (patch P03).
//
// Machlator builds its APK with tools/build_apk.py. This file does what that script does, in Gradle:
//  - native code: CMakeLists.txt next to this file (the upstream source lists, plus build_apk.py's flags)
//  - Kotlin: android-app/src/main/kotlin, compiled against the Steam client's libraries (tools/steam_libs.py)
//  - Zink: Mesa's OpenGL-over-Vulkan libraries from the release that tools/zink_libs.py names
//  - assets/licenses: the licence texts build_apk.py puts in the APK
//  - assets/pc: tools/machlator_host.py, which build_apk.py leaves out
// The pinned versions, sizes and SHA-256 sums are read from tools/steam_libs.py and tools/zink_libs.py, so the
// upstream files stay the one place they are written.

import com.android.build.api.variant.LibraryAndroidComponentsExtension
import java.io.File
import java.net.URI
import java.security.MessageDigest
import java.util.zip.ZipFile
import java.util.zip.ZipInputStream
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.kotlin.android)
}

val macDir: File = projectDir.parentFile
val upstreamApp: File = macDir.resolve("android-app")

// -PmacArch=high: the processor level that the owner's own Machlator was built with, for one phone or for a comparison. The usual level runs on every
// 64-bit phone with Android 13. Of 2.6 million instructions the higher one changes 455, all of them loads and stores of shared variables with an offset
// (docs/AUDIT_2026-12-25.md, 5.1). Such a build looks at the processor before it offers Mac games (MacProcessor.kt).
val macHigh: Boolean = providers.gradleProperty("macArch").orNull == "high"

android {
    namespace = "com.K1rAQu.Machlator"
    compileSdk = 36
    // tools/toolchain.py NDK_VERSION (r26d): the NDK Machlator is built and tested with.
    ndkVersion = "26.3.11579264"

    defaultConfig {
        minSdk = 33
        ndk { abiFilters += "arm64-v8a" }
        externalNativeBuild {
            cmake {
                arguments += listOf("-DANDROID_STL=c++_static")
                if (macHigh) arguments += "-DMLR_ARCH=armv8.5-a+dotprod+fp16+i8mm+bf16+lse+rcpc+crypto"
            }
        }
        buildConfigField("boolean", "HIGH_ARCH", "$macHigh")
    }

    externalNativeBuild {
        cmake {
            path = file("CMakeLists.txt")
            version = "3.22.1"
        }
    }

    sourceSets["main"].apply {
        manifest.srcFile(upstreamApp.resolve("src/main/AndroidManifest.xml"))
        kotlin.srcDir(upstreamApp.resolve("src/main/kotlin"))
        kotlin.srcDir(file("kotlin"))   // Allulator's own Kotlin for Machlator (MacDirs.kt)
        res.srcDir(upstreamApp.resolve("src/main/res"))
        assets.srcDir(upstreamApp.resolve("src/main/assets"))
    }
    sourceSets["test"].kotlin.srcDir(file("test"))
    sourceSets["test"].java.srcDir(rootProject.file("core/src/testLinks"))

    buildFeatures { buildConfig = true }

    testOptions { unitTests.isIncludeAndroidResources = true }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

kotlin {
    compilerOptions { jvmTarget.set(JvmTarget.JVM_17) }
}

// ---- Pins read from the upstream tools -------------------------------------------------------------------------

data class SteamLib(val group: String, val artifact: String, val version: String, val file: String,
                    val size: Long, val sha256: String)

val steamLibsPy: String = macDir.resolve("tools/steam_libs.py").readText()
val steamLibs: List<SteamLib> =
    Regex("""\("([\w.]+)", "([\w.-]+)", "([\w.-]+)", "([\w.-]+)", (\d+), "([0-9a-f]{64})"\)""")
        .findAll(steamLibsPy)
        .map { m -> m.groupValues.let { SteamLib(it[1], it[2], it[3], it[4], it[5].toLong(), it[6]) } }
        .toList()
fun pySet(name: String): Set<String> =
    Regex("""(?m)^$name = \{([^}]*)\}""").find(steamLibsPy)?.groupValues?.get(1)
        ?.let { body -> Regex(""""([^"]+)"""").findAll(body).map { it.groupValues[1] }.toSet() }
        ?: error("engines/mac/tools/steam_libs.py: $name not found")
// steam_libs.for_apk(): everything but NOT_IN_APK (the Kotlin stdlib, which the Kotlin plugin brings itself, and
// annotations) and PC_ONLY (the desktop zstd-jni jar; the APK takes the .aar).
val steamNotInApk = pySet("NOT_IN_APK")
val steamPcOnly = pySet("PC_ONLY")
val steamForApk = steamLibs.filter { it.artifact !in steamNotInApk && it.file !in steamPcOnly }
val steamNotice: String = Regex("(?s)NOTICE = \"\"\"(.*?)\"\"\"").find(steamLibsPy)?.groupValues?.get(1)
    ?: error("engines/mac/tools/steam_libs.py: NOTICE not found")
check(steamLibs.size >= 30 && steamForApk.any { it.artifact == "javasteam" }) {
    "engines/mac/tools/steam_libs.py: LIBS no longer reads as expected (${steamLibs.size} entries)"
}

val zinkLibsPy: String = macDir.resolve("tools/zink_libs.py").readText()
fun pyValue(name: String): String = Regex("""(?m)^$name = "?([^"\r\n]+)"?""").find(zinkLibsPy)?.groupValues?.get(1)
    ?: error("engines/mac/tools/zink_libs.py: $name not found")
val zinkTag = pyValue("TAG")
val zinkSize = pyValue("SIZE").toLong()
val zinkSha256 = pyValue("SHA256")

fun steamNotation(lib: SteamLib) =
    "${lib.group}:${lib.artifact}:${lib.version}" + if (lib.file.endsWith(".aar")) "@aar" else ""

dependencies {
    implementation(project(":core"))   // MacBridge implements its GameEngine
    implementation(project(":ui"))     // the menu over a running game (GameMenu), which MacMenu fills
    // Not transitive: the set is exactly what steam_libs.py lists, as build_apk.py compiles and dexes it.
    for (lib in steamForApk) {
        implementation(steamNotation(lib)) { isTransitive = false }
    }
    testImplementation(libs.junit)
    testImplementation(libs.robolectric)
}

// The same libraries in a configuration of their own, so their files can be checked against steam_libs.py whatever
// versions the rest of the app later resolves.
val machlatorSteamPinned: Configuration by configurations.creating {
    isCanBeConsumed = false
    isCanBeResolved = true
    isTransitive = false
}
dependencies {
    for (lib in steamForApk) machlatorSteamPinned(steamNotation(lib))
}

fun sha256(f: File): String = MessageDigest.getInstance("SHA-256").let { md ->
    f.inputStream().use { input ->
        val buf = ByteArray(1 shl 20)
        while (true) {
            val n = input.read(buf)
            if (n < 0) break
            md.update(buf, 0, n)
        }
    }
    md.digest().joinToString("") { "%02x".format(it) }
}

// ---- Tasks -----------------------------------------------------------------------------------------------------

// Checks the Steam libraries against steam_libs.py, then writes the licence texts that build_apk.py puts in
// assets/licenses: Machlator's own, the third-party code in its runtime, Kotlin's, and those inside the libraries.
abstract class MachlatorLicenses : DefaultTask() {
    @get:InputFiles abstract val steamFiles: ConfigurableFileCollection
    @get:Input abstract val expected: MapProperty<String, String>
    @get:Input abstract val notice: Property<String>
    @get:InputFiles abstract val fixedTexts: ConfigurableFileCollection
    @get:Input abstract val fixedNames: ListProperty<String>
    @get:OutputDirectory abstract val outputDir: DirectoryProperty

    @TaskAction
    fun run() {
        val want = expected.get()
        val files = steamFiles.files.associateBy { it.name }
        val missing = want.keys - files.keys
        if (missing.isNotEmpty()) throw GradleException("Steam libraries not resolved: $missing")
        for ((name, spec) in want) {
            val (size, digest) = spec.split(":")
            val f = files.getValue(name)
            if (f.length() != size.toLong() || sha(f) != digest) {
                throw GradleException("$name does not match engines/mac/tools/steam_libs.py (size $size, SHA-256 $digest)")
            }
        }
        val out = outputDir.get().asFile.resolve("licenses")
        out.deleteRecursively()
        out.mkdirs()
        fixedTexts.files.sortedBy { it.absolutePath }.zip(fixedNames.get().let { names ->
            fixedTexts.files.sortedBy { it.absolutePath }.map { f -> names.first { it.startsWith(f.absolutePath + "=") } }
        }).forEach { (src, entry) -> src.copyTo(out.resolve(entry.substringAfter("=")), overwrite = true) }
        val licence = Regex("(META-INF/)?(LICEN[SC]E|NOTICE)[^/]*", RegexOption.IGNORE_CASE)
        for (f in want.keys.sorted().map { files.getValue(it) }) {
            // build_apk.py reads the zstd-jni .aar's classes.jar (steam_libs._from_aar) under this name.
            val stem = if (f.name.endsWith(".aar")) "zstd-jni-android-classes" else f.nameWithoutExtension
            ZipFile(f).use { zf ->
                val jar = if (f.name.endsWith(".aar")) zf.getEntry("classes.jar") else null
                if (jar != null) {
                    ZipInputStream(zf.getInputStream(jar)).use { zin ->
                        generateSequence { zin.nextEntry }.forEach { e ->
                            if (!e.isDirectory && licence.matches(e.name)) {
                                out.resolve("Steam-$stem-${File(e.name).nameWithoutExtension}.txt").writeBytes(zin.readBytes())
                            }
                        }
                    }
                } else {
                    for (e in zf.entries()) {
                        if (!e.isDirectory && licence.matches(e.name)) {
                            out.resolve("Steam-$stem-${File(e.name).nameWithoutExtension}.txt")
                                .writeBytes(zf.getInputStream(e).readBytes())
                        }
                    }
                }
            }
        }
        out.resolve("Steam-LIBRARIES.txt").writeText(notice.get())
    }

    private fun sha(f: File): String = MessageDigest.getInstance("SHA-256").let { md ->
        f.inputStream().use { input ->
            val buf = ByteArray(1 shl 20)
            while (true) {
                val n = input.read(buf)
                if (n < 0) break
                md.update(buf, 0, n)
            }
        }
        md.digest().joinToString("") { "%02x".format(it) }
    }
}

// zink_libs.for_apk(): downloads the Machlator-Zink release, checks its size and SHA-256, and takes libEGL_mesa.so,
// libgallium-*.so and the Mesa-*.txt licences out of it.
abstract class MachlatorZink : DefaultTask() {
    @get:Input abstract val tag: Property<String>
    @get:Input abstract val size: Property<Long>
    @get:Input abstract val sha256: Property<String>
    @get:Internal abstract val cacheDir: DirectoryProperty
    @get:OutputDirectory abstract val jniDir: DirectoryProperty
    @get:OutputDirectory abstract val assetsDir: DirectoryProperty

    @TaskAction
    fun run() {
        val name = "machlator-zink-${tag.get()}.zip"
        val archive = cacheDir.get().asFile.resolve(name)
        fun ok() = archive.isFile && archive.length() == size.get() && sha(archive) == sha256.get()
        if (!ok()) {
            archive.parentFile.mkdirs()
            val url = "https://github.com/K1rAQu/Machlator-Zink/releases/download/${tag.get()}/$name"
            logger.lifecycle("downloading $url")
            val part = File(archive.path + ".part")
            URI(url).toURL().openStream().use { input -> part.outputStream().use { input.copyTo(it) } }
            part.renameTo(archive)
            if (!ok()) {
                archive.delete()
                throw GradleException("$name does not match engines/mac/tools/zink_libs.py; nothing was kept")
            }
        }
        val libs = jniDir.get().asFile.resolve("arm64-v8a")
        val texts = assetsDir.get().asFile.resolve("licenses")
        listOf(libs, texts).forEach { it.deleteRecursively(); it.mkdirs() }
        ZipFile(archive).use { zf ->
            for (e in zf.entries()) {
                val target = when {
                    Regex("""lib[\w.-]+\.so""").matches(e.name) -> libs
                    Regex("""Mesa-[\w.-]+\.txt""").matches(e.name) -> texts
                    else -> null
                } ?: continue
                target.resolve(e.name).writeBytes(zf.getInputStream(e).readBytes())
            }
        }
        val got = libs.list().orEmpty().sorted()
        if (got.size != 2 || "libEGL_mesa.so" !in got || got.none { it.startsWith("libgallium-") } ||
            texts.list().isNullOrEmpty()) {
            throw GradleException("$name does not hold libEGL_mesa.so, libgallium-*.so and the Mesa-*.txt licences: $got")
        }
    }

    private fun sha(f: File): String = MessageDigest.getInstance("SHA-256").let { md ->
        f.inputStream().use { input ->
            val buf = ByteArray(1 shl 20)
            while (true) {
                val n = input.read(buf)
                if (n < 0) break
                md.update(buf, 0, n)
            }
        }
        md.digest().joinToString("") { "%02x".format(it) }
    }
}

// The program a PC runs to lend its Mac games to the phone (MacPc.kt saves it to a folder): assets/pc, from tools/.
abstract class MachlatorPcProgram : DefaultTask() {
    @get:InputFile abstract val program: RegularFileProperty
    @get:OutputDirectory abstract val outputDir: DirectoryProperty

    @TaskAction
    fun run() {
        val from = program.get().asFile
        from.copyTo(outputDir.get().asFile.resolve("pc/${from.name}"), overwrite = true)
    }
}

// build_apk.py LICENSE_FILES, and the two Kotlin texts it takes from the compiler (allulator/licenses: Kotlin's
// license/ folder at the version this build compiles with).
val fixedLicences = listOf(
    macDir.resolve("LICENSE") to "LICENSE.txt",
    macDir.resolve("THIRD_PARTY_NOTICES.md") to "THIRD_PARTY_NOTICES.md",
    macDir.resolve("runtime/third_party/lsfg/LICENSE") to "GPL-3.0.txt",
    macDir.resolve("runtime/third_party/dxbc/LICENSE.md") to "DXVK-zlib.txt",
    macDir.resolve("runtime/third_party/fsr3/LICENSE.txt") to "AMD-FidelityFX-MIT.txt",
    macDir.resolve("runtime/third_party/fsr4lite/AMD-FidelityFX-SDK-MIT.txt") to "AMD-FidelityFX-SDK-MIT.txt",
    projectDir.resolve("licenses/Kotlin-Apache-2.0.txt") to "Kotlin-Apache-2.0.txt",
    projectDir.resolve("licenses/Kotlin-NOTICE.txt") to "Kotlin-NOTICE.txt",
)

val machlatorLicenses = tasks.register<MachlatorLicenses>("machlatorLicenses") {
    steamFiles.from(machlatorSteamPinned)
    expected.set(steamForApk.associate { it.file to "${it.size}:${it.sha256}" })
    notice.set(steamNotice)
    fixedTexts.from(fixedLicences.map { it.first })
    fixedNames.set(fixedLicences.map { "${it.first.absolutePath}=${it.second}" })
    outputDir.set(layout.buildDirectory.dir("generated/machlator/licenses"))
}

val machlatorZink = tasks.register<MachlatorZink>("machlatorZink") {
    tag.set(zinkTag)
    size.set(zinkSize)
    sha256.set(zinkSha256)
    cacheDir.set(rootProject.layout.projectDirectory.dir(".deps/machlator-zink"))
    jniDir.set(layout.buildDirectory.dir("generated/machlator/zink/jni"))
    assetsDir.set(layout.buildDirectory.dir("generated/machlator/zink/assets"))
}

val machlatorPcProgram = tasks.register<MachlatorPcProgram>("machlatorPcProgram") {
    program.set(macDir.resolve("tools/machlator_host.py"))
    outputDir.set(layout.buildDirectory.dir("generated/machlator/pc"))
}

extensions.getByType(LibraryAndroidComponentsExtension::class.java).onVariants { variant ->
    variant.sources.assets?.addGeneratedSourceDirectory(machlatorPcProgram, MachlatorPcProgram::outputDir)
    variant.sources.assets?.addGeneratedSourceDirectory(machlatorLicenses, MachlatorLicenses::outputDir)
    variant.sources.assets?.addGeneratedSourceDirectory(machlatorZink, MachlatorZink::assetsDir)
    variant.sources.jniLibs?.addGeneratedSourceDirectory(machlatorZink, MachlatorZink::jniDir)
}

// The Steam libraries are checked before anything is compiled against them.
tasks.named("preBuild") { dependsOn(machlatorLicenses) }
