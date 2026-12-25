pluginManagement {
    repositories {
        google()
        // Зеркало Maven Central от Google: выручает, когда основной сервер отвечает «слишком много запросов».
        maven("https://maven-central.storage-download.googleapis.com/maven2/")
        mavenCentral()
        gradlePluginPortal()
    }
}
dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        // Зеркало Maven Central от Google: выручает, когда основной сервер отвечает «слишком много запросов».
        maven("https://maven-central.storage-download.googleapis.com/maven2/")
        mavenCentral()
    }
}
rootProject.name = "karaoke-mic"
include(":app")
