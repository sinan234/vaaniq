pluginManagement { repositories { google(); mavenCentral(); gradlePluginPortal() } }
dependencyResolutionManagement { repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS); repositories { google(); mavenCentral() } }
rootProject.name = "vaaniq-android"
include(":app", ":core-domain", ":core-android", ":security-storage", ":engine-api", ":engine-llama", ":feature-ui")
