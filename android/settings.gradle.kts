pluginManagement {
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}
dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.PREFER_SETTINGS)
    repositories {
        google()
        mavenCentral()
        maven("https://storage.googleapis.com/download.flutter.io")
    }
}
rootProject.name = "CmfCompanion"
include(":app")

// Everything X's Flutter screens (../flutter_ui), built into the app as a module.
apply(from = File(settingsDir.parentFile, "flutter_ui/.android/include_flutter.groovy"))
