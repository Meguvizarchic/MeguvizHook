import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import org.jetbrains.kotlin.gradle.dsl.KotlinVersion

plugins {
    alias(libs.plugins.kotlin.jvm)
}

dependencies {
    api(project(":hook-api"))
    api(project(":hook-core"))

    testImplementation(project(":hook-testing"))
    testImplementation(libs.junit)
}

kotlin {
    // Published metadata and stdlib stay at 2.4 so Kotlin 2.3 consumers can read them, as in 1.2.0.
    coreLibrariesVersion = "2.4.21"
    compilerOptions {
        languageVersion.set(KotlinVersion.KOTLIN_2_4)
        apiVersion.set(KotlinVersion.KOTLIN_2_4)
        jvmTarget.set(JvmTarget.JVM_17)
    }
}
