pluginManagement {
    repositories { google(); mavenCentral(); gradlePluginPortal() }
    plugins { id("com.android.application") version "9.5.3" }
}

val hookRepo = providers.gradleProperty("hookRepo").orNull?.takeIf { it.isNotBlank() } ?: error("Set -PhookRepo to the candidate Maven repository")
val refRepo = providers.gradleProperty("refRepo").orNull?.takeIf { it.isNotBlank() } ?: error("Set -PrefRepo to the candidate Maven repository")
val dexRepo = providers.gradleProperty("dexRepo").orNull?.takeIf { it.isNotBlank() } ?: error("Set -PdexRepo to the candidate Maven repository")
val bomRepo = providers.gradleProperty("bomRepo").orNull?.takeIf { it.isNotBlank() } ?: error("Set -PbomRepo to the candidate BOM repository")
val metadataMode = providers.gradleProperty("metadataMode").orElse("gradle").get()
require(metadataMode in setOf("gradle", "pom")) { "metadataMode must be gradle or pom" }

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        listOf("io.github.jichuo1.meguviz.hook" to hookRepo,
            "io.github.jichuo1.meguviz" to refRepo,
            "io.github.jichuo1.dexmeguviz" to dexRepo).forEach { (candidateGroup, candidateRepo) ->
            exclusiveContent {
                forRepository {
                    maven {
                        url = uri(candidateRepo)
                        metadataSources {
                            if (metadataMode == "gradle") gradleMetadata()
                            else { mavenPom(); ignoreGradleMetadataRedirection() }
                        }
                    }
                }
                filter {
                    if (candidateGroup == "io.github.jichuo1.meguviz") {
                        // Ref and the BOM share a group. Enumerating the Ref modules makes their
                        // route disjoint from the BOM; exclusive filters support inclusions only.
                        includeModule(candidateGroup, "meguviz-ref-core")
                        includeModule(candidateGroup, "meguviz-ref-diagnostics")
                        includeModule(candidateGroup, "meguviz-ref-android")
                    } else includeGroup(candidateGroup)
                }
            }
        }
        exclusiveContent {
            forRepository {
                maven {
                    url = uri(bomRepo)
                    metadataSources {
                        if (metadataMode == "gradle") gradleMetadata()
                        else { mavenPom(); ignoreGradleMetadataRedirection() }
                    }
                }
            }
            filter { includeModule("io.github.jichuo1.meguviz", "meguviz-bom") }
        }
        google()
        mavenCentral()
    }
}

rootProject.name = "dex-ref-hook-independent-consumer"
include(":app")
