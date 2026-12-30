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
        maven {
            url = uri("https://jitpack.io")
            // JitPack may only supply android-vad, nothing else.
            content { includeGroup("com.github.gkonovalov.android-vad") }
        }
    }
}

rootProject.name = "HeyPause"
include(":app")
