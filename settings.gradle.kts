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

rootProject.name = "Vails"
include(":app", ":contract", ":core", ":features:art", ":features:converter", ":features:editor", ":plugin:art", ":plugin:converter", ":plugin:editor")
