pluginManagement {
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
    }
}

rootProject.name = "Allulator"

include(":app")
include(":core")

// Engines: each one is an Android library built from its vendored tree. engines/<engine>/allulator holds the glue.
include(":engine-mac")
project(":engine-mac").projectDir = file("engines/mac/allulator")
include(":engine-nx")
project(":engine-nx").projectDir = file("engines/nx/runtime/android/app")
include(":engine-wine")
project(":engine-wine").projectDir = file("engines/wine/app")
