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
        applicationId = "com.allulator.app"
        // Android 13+: what the Switch 2 engine needs (docs/ALLULATOR_PLAN.md, Q4).
        minSdk = 33
        // 28 on purpose: the Windows engine runs Wine / Box64 binaries from app storage, which Android
        // blocks for apps that target 29 or newer (engines/wine/app/build.gradle keeps 28 for this). C2 in the plan.
        targetSdk = 28
        versionCode = 1
        versionName = "0.1.0"

        ndk { abiFilters += listOf("arm64-v8a") }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            // Until release signing (P41): test builds of the release type install with the debug key.
            signingConfig = signingConfigs.getByName("debug")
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
            // P08: the PS4 libraries are prebuilt and pinned by hash. They go in as they are, not through llvm-strip.
            if (providers.gradleProperty("ps4").orNull == "true")
                keepDebugSymbols += rootDir.resolve(".deps/ps4/dual-stage/jniLibs/arm64-v8a").listFiles().orEmpty().map { "**/${it.name}" }
        }
        // P12: junixsocket (a dependency of engines/wine) carries its libraries for Windows, macOS, AIX and OS/400 as plain
        // files under lib/, some names twice (one per processor). None of them runs on Android.
        resources { excludes += "lib/*-clang/**" }
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    lint {
        // targetSdk 28 is deliberate (see above).
        disable += "ExpiredTargetSdkVersion"
        disable += "OldTargetApi"
    }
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

    implementation(platform(libs.compose.bom))
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.compose.ui)
    implementation(libs.compose.ui.tooling.preview)
    implementation(libs.compose.material3)
    debugImplementation(libs.compose.ui.tooling)

    testImplementation(libs.junit)
}
