plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
}

android {
    namespace = "com.allulator.app"
    compileSdk = 36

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
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        compose = true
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

dependencies {
    implementation(project(":core"))

    implementation(platform(libs.compose.bom))
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.compose.ui)
    implementation(libs.compose.ui.tooling.preview)
    implementation(libs.compose.material3)
    debugImplementation(libs.compose.ui.tooling)

    testImplementation(libs.junit)
}
