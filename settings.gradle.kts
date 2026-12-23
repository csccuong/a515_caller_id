pluginManagement {
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
        maven("https://maven.google.com")
        maven("https://jitpack.io")
    }
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
        maven("https://jitpack.io")
        maven("https://maven.google.com")
        maven("https://dl-maven-android.mintegral.com/repository/mbridge_android_sdk_oversea")
        maven("https://artifact.bytedance.com/repository/pangle/")
        maven("https://maven.pkg.github.com/cscappstudio/csc_ads_lib") {
            credentials {
                username = "csccuong"
                password = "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"
            }
        }
    }
}

rootProject.name = "CallerIdApp"
include(":app")
