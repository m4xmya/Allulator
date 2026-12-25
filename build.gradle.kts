import com.android.build.api.variant.LibraryAndroidComponentsExtension

plugins {
    alias(libs.plugins.android.application) apply false
    alias(libs.plugins.android.library) apply false
    alias(libs.plugins.kotlin.android) apply false
    alias(libs.plugins.kotlin.compose) apply false
}

// -PcoreLibs=<folder>: the consoles' cores come ready from it, <core>/arm64-v8a/lib<core>core.so, instead of being built here.
// GitHub builds each one on a machine of its own (.github/workflows/build.yml).
providers.gradleProperty("coreLibs").orNull?.let { ready ->
    subprojects {
        val core = name.removePrefix("core-")
        if (core != name) plugins.withId("com.android.library") {
            extensions.getByType(LibraryAndroidComponentsExtension::class.java).finalizeDsl { android ->
                android.externalNativeBuild.cmake.path = null
                android.sourceSets.getByName("main").jniLibs.srcDir(rootProject.file("$ready/$core"))
            }
        }
    }
}
