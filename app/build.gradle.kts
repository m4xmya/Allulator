plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
}

android {
    namespace = "com.allulator.app"
    compileSdk = 36
    // The NDK the engines build with: the app's packaging strips their libraries' debug symbols with its llvm-strip.
    ndkVersion = "26.3.11579264"

    defaultConfig {
        // Android 13+: what the Switch 2 engine needs (docs/ALLULATOR_PLAN.md, Q4).
        minSdk = 33
        // 28 on purpose: the Windows engine runs Wine / Box64 binaries from app storage, which Android
        // blocks for apps that target 29 or newer (engines/wine/app/build.gradle keeps 28 for this). C2 in the plan.
        targetSdk = 28
        versionCode = 10
        versionName = "0.6.1"

        ndk { abiFilters += listOf("arm64-v8a") }
    }

    // The same app under two names, from one build of the engines: this module has no native code of its own, so the second APK only packs once more.
    // Phones of OnePlus, OPPO, realme and Xiaomi keep lists of apps by name and hold every other one to lower clock rates; the name of a benchmark is
    // on them. Both can be installed side by side, each with its own data. The second can't be beside the benchmark whose name it has.
    // -PspoofAppId=... builds it under another name.
    flavorDimensions += "pkg"
    productFlavors {
        create("standard") {
            dimension = "pkg"
            isDefault = true
            applicationId = "com.allulator.app"
        }
        create("ludashi") {
            dimension = "pkg"
            applicationId = providers.gradleProperty("spoofAppId").orElse("com.ludashi.benchmark").get()
        }
    }

    // P41: the owner's own key, named by the environment (docs/SIGNING.md). Without it a build is signed with the debug key of the
    // computer that made it: it installs, but not over a build from another computer, GitHub's included.
    val ownKey = System.getenv("ALLULATOR_KEYSTORE")?.takeIf(String::isNotEmpty)
    if (ownKey != null) signingConfigs.create("own") {
        storeFile = file(ownKey)
        storePassword = System.getenv("ALLULATOR_KEYSTORE_PASSWORD")
        keyAlias = System.getenv("ALLULATOR_KEY_ALIAS")
        keyPassword = System.getenv("ALLULATOR_KEY_PASSWORD") ?: System.getenv("ALLULATOR_KEYSTORE_PASSWORD")
    }

    // Valve's own Steam client files, which engines/wine carries for its Steam login. Allulator has no stores (Q3), nothing here
    // reads them, and they are not ours to pass on. The rest of the pattern is aapt's default.
    androidResources {
        ignoreAssetsPattern = "!.svn:!.git:!.ds_store:!*.scc:.*:<dir>_*:!CVS:!thumbs.db:!picasa.ini:!*~:!ludashisteam"
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            signingConfig = signingConfigs.getByName(if (ownKey != null) "own" else "debug")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    // P12: every engine's native libraries are extracted to files at install. Winlator and Machlator load theirs
    // from files; nx loads from the APK or from files alike (vka_driver.c finds its hooks beside libnxhost.so).
    packaging {
        jniLibs {
            useLegacyPackaging = true
        }
        // P12: junixsocket (a dependency of engines/wine) carries its libraries for Windows, macOS, AIX and OS/400 as plain
        // files under lib/, some names twice (one per processor). None of them runs on Android.
        resources { excludes += "lib/*-clang/**" }
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    // -Pscreens=true: the whole app with its three real engines, drawn on the computer (WholeAppTest). Off in CI: it makes a second,
    // debug set of every engine's assets. The tests' manifest is the app's own, which decides between the engines' (hence the full
    // class names in it).
    if (providers.gradleProperty("screens").orNull == "true") {
        testOptions { unitTests.isIncludeAndroidResources = true }
        sourceSets.getByName("test").manifest.srcFile("src/main/AndroidManifest.xml")
    }

    lint {
        // targetSdk 28 is deliberate (see above).
        disable += "ExpiredTargetSdkVersion"
        disable += "OldTargetApi"
    }
}

// The licence texts the app shows (legal.txt): assets/legal/<n>.txt and assets/legal/index.txt ("title|about|asset").
abstract class LegalTexts : DefaultTask() {
    @get:InputFile abstract val list: RegularFileProperty
    @get:InputFiles abstract val texts: ConfigurableFileCollection
    @get:Internal abstract val root: DirectoryProperty
    @get:OutputDirectory abstract val outputDir: DirectoryProperty

    @TaskAction
    fun run() {
        val out = outputDir.get().asFile.resolve("legal")
        out.deleteRecursively()
        out.mkdirs()
        val index = rows(list.get().asFile).mapIndexed { i, (title, about, path) ->
            root.get().asFile.resolve(path).copyTo(out.resolve("$i.txt"))
            "$title|$about|legal/$i.txt"
        }
        out.resolve("index.txt").writeText(index.joinToString("\n"))
    }

    companion object {
        fun rows(list: File) = list.readLines().filter { it.isNotBlank() && !it.startsWith("#") }
            .map { line -> line.split("|").map(String::trim).also { require(it.size == 3) { "legal.txt: $line" } } }
    }
}

val legalTexts = tasks.register<LegalTexts>("legalTexts") {
    list.set(layout.projectDirectory.file("legal.txt"))
    root.set(rootProject.layout.projectDirectory)
    texts.from(LegalTexts.rows(file("legal.txt")).map { rootProject.file(it[2]) })
    outputDir.set(layout.buildDirectory.dir("generated/legal"))
}

androidComponents.onVariants { variant ->
    variant.sources.assets?.addGeneratedSourceDirectory(legalTexts, LegalTexts::outputDir)
}

kotlin {
    compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) }
}

// P09: the engines bring the same Java libraries under different module names, which Gradle cannot match, so the app
// would hold two copies of their classes. Each older one is moved to the newer one engines/mac pins
// (engines/mac/tools/steam_libs.py), which is the same library continued under a new name.
//   Bouncy Castle: wine bcprov-jdk15on 1.68 -> bcprov-jdk18on 1.83 (mac)
//   OkHttp / Okio: wine okhttp 4.9.3, okio 2.x -> okhttp-jvm 5.3.2, okio-jvm 3.16.4 (mac). OkHttp 5 keeps 4's API.
// Same-named modules in two versions (zstd-jni, xz, kotlinx-*) resolve to the newer by Gradle's own rule.
configurations.configureEach {
    resolutionStrategy.dependencySubstitution {
        substitute(module("org.bouncycastle:bcprov-jdk15on")).using(module("org.bouncycastle:bcprov-jdk18on:1.83"))
        substitute(module("com.squareup.okhttp3:okhttp")).using(module("com.squareup.okhttp3:okhttp-jvm:5.3.2"))
        substitute(module("com.squareup.okio:okio")).using(module("com.squareup.okio:okio-jvm:3.16.4"))
    }
}

dependencies {
    implementation(project(":core"))
    implementation(project(":shell"))
    // The engines (P09): each one a library built from its vendored tree
    implementation(project(":engine-wine"))
    implementation(project(":engine-nx"))
    implementation(project(":engine-mac"))
    implementation(project(":engine-retro"))

    implementation(platform(libs.compose.bom))
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.compose.ui)
    implementation(libs.compose.ui.tooling.preview)
    implementation(libs.compose.material3)
    debugImplementation(libs.compose.ui.tooling)

    testImplementation(libs.junit)
    testImplementation(libs.robolectric)
    testImplementation(platform(libs.compose.bom))
    testImplementation(libs.compose.ui.test.junit4)
}

// One APK is packed after the other. Both at once, 680 MB each, ended once in a failure that the next run did not have (25 December 2026)
tasks.matching { it.name == "packageLudashiRelease" }.configureEach { mustRunAfter("packageStandardRelease") }
