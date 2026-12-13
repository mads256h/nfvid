pluginManagement {
    repositories {
        google {
            content {
                includeGroupByRegex("com\\.android.*")
                includeGroupByRegex("com\\.google.*")
                includeGroupByRegex("androidx.*")
            }
        }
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

rootProject.name = "nfvid"
include(":app")

// FFmpeg software decoders, the fallback for formats without a hardware
// decoder: nextlib, built from the third_party/nextlib submodule, prepared by
// third_party/patch-nextlib.sh.
val nextlib = file("third_party/nextlib")
fun agpVersion(catalog: File) = Regex("""(?m)^agp = "(.*)"$""").find(catalog.readText())?.groupValues?.get(1)
check(file("$nextlib/settings.gradle.kts").exists()) {
    "third_party/nextlib is missing: run `git submodule update --init` and `third_party/patch-nextlib.sh`"
}
check(
    file("$nextlib/ffmpeg/setup.sh").readText().contains("SETUP_HASH") &&
        agpVersion(file("$nextlib/gradle/libs.versions.toml")) == agpVersion(file("gradle/libs.versions.toml")),
) {
    "third_party/nextlib is not prepared for this build: run `third_party/patch-nextlib.sh`"
}
includeBuild(nextlib) {
    dependencySubstitution {
        substitute(module("io.github.anilbeesetti:nextlib-media3ext")).using(project(":media3ext"))
    }
}
