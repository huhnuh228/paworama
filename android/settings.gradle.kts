pluginManagement { repositories { google(); mavenCentral(); gradlePluginPortal() } }
dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories { google(); mavenCentral() }
}
rootProject.name = "Paworama"
include(":app")
include(":ui:design-system")
include(":core:model")
include(":core:common")
include(":core:storage")
include(":core:network")
include(":core:engine")
include(":feature:library")
include(":feature:preview")
include(":feature:live-wallpaper")
include(":feature:devices")
include(":feature:playlists")
include(":feature:settings")
