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
        // HONOR's own repository, only for the AI FreeGrip kit.
        exclusiveContent {
            forRepository { maven("https://developer.honor.com/repo") }
            filter { includeGroup("com.hihonor.mcs") }
        }
    }
}
rootProject.name = "Magic-Capsule-Noti"
include(":app")
