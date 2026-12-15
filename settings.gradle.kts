pluginManagement {
    repositories {
        google {
            content {
                includeGroupByRegex("com\\.android.*")
                includeGroupByRegex("com\\.google.*")
                includeGroupByRegex("androidx.*")
            }
        }
        mavenCentral()
        gradlePluginPortal()
    }
}
dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    // termlib (org.connectbot), sshj and BouncyCastle are all on Maven Central — no JitPack.
    repositories {
        google()
        mavenCentral()
    }
}

rootProject.name = "Leitstand"
include(":app")
