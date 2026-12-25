pluginManagement {
    repositories {
        google()
        maven("https://maven-central.storage-download.googleapis.com/maven2/") // miroir Google de Maven Central (évite les refus « trop de requêtes »)
        mavenCentral(); gradlePluginPortal()
    }
}
dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        maven("https://maven-central.storage-download.googleapis.com/maven2/") // miroir Google de Maven Central (évite les refus « trop de requêtes »)
        mavenCentral()
    }
}
rootProject.name = "Temoin"
include(":app", ":core", ":desktop")
// La nouvelle application (docs/REPRENDRE-ICI.md) ; « :app » est l'ancienne, gelée.
include(":temoin:contrat", ":temoin:envoi", ":temoin:media", ":temoin:capture", ":temoin:app")
