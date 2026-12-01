pluginManagement {
    repositories { google(); mavenCentral(); gradlePluginPortal() }
}
dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
        // Public Maven Central mirror fallback for transient 404s from the primary endpoint.
        maven { url = uri("https://maven-central.storage-download.googleapis.com/maven2/") }
    }
}
rootProject.name = "KumarJarvis"
include(":app")
