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
include(":shell")
include(":ui")

// Engines: each one is an Android library built from its vendored tree. engines/<engine>/allulator holds the glue.
include(":engine-mac")
project(":engine-mac").projectDir = file("engines/mac/allulator")
include(":engine-nx")
// P05: the nx packer's stage is made before Gradle runs, because engines/nx reads it while it is configured.
if (providers.gradleProperty("nxPackEngine").orNull == "native" && providers.gradleProperty("nxPackStage").orNull != null &&
    !file("build/nx-stage/.complete").isFile && providers.gradleProperty("nxPackStage").get().endsWith("build/nx-stage")) {
    throw GradleException("engines/nx needs its packer stage: run python3 engines/nx/allulator/make_stage.py " +
        "(or build with -PnxPackEngine=fake)")
}
project(":engine-nx").projectDir = file("engines/nx/runtime/android/app")
include(":engine-wine")
project(":engine-wine").projectDir = file("engines/wine/app")

// The consoles: one engine for all, and a module for each console's core.
include(":engine-retro")
project(":engine-retro").projectDir = file("engines/retro/allulator")
for (core in listOf("ps1", "ps2", "psp", "vita", "n64", "ds", "3ds", "gc", "gb")) {
    include(":core-$core")
    project(":core-$core").projectDir = file("engines/retro/allulator/cores/$core")
}
