plugins {
    alias(libs.plugins.android.library) apply false
    alias(libs.plugins.android.application) apply false
    alias(libs.plugins.kotlin.jvm) apply false
    alias(libs.plugins.animalsniffer) apply false
}

subprojects {
    group = "io.github.jichuo1.meguviz.hook"
    val requestedVersion = providers.gradleProperty("mavenVersion").orElse("1.2.3").get()
    require(requestedVersion.matches(Regex("[A-Za-z0-9][A-Za-z0-9._+-]*"))) {
        "mavenVersion must be a valid single Maven version component"
    }
    version = requestedVersion
}

// Shared configuration for the pure JVM modules. No Android, framework, Binder, JNI or Rust types
// are allowed on these compile classpaths; the backend adapters depend on them, never the reverse.
configure(listOf(project(":hook-api"), project(":hook-core"), project(":hook-dsl"), project(":hook-testing"), project(":sample-java-contracts"), project(":sample-kotlin-contracts"))) {
    apply(plugin = "java-library")

    extensions.configure<JavaPluginExtension> {
        // Same level as the backends and bridges. D8 handles it for Android minSdk 27.
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
        withSourcesJar()
    }

    tasks.withType<JavaCompile>().configureEach {
        options.encoding = "UTF-8"
        options.release.set(17)
        options.compilerArgs.addAll(listOf("-Xlint:all", "-Xlint:-options", "-Werror"))
    }

    tasks.withType<Test>().configureEach {
        testLogging {
            events("passed", "failed", "skipped")
            exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL
        }
    }
}

// These modules compile against the JDK but run on Android: reject calls that API 27 lacks and D8 cannot backport.
val androidApiSignature = "com.toasttab.android:gummy-bears-api-27:${libs.versions.gummybears.get()}@signature"
listOf(":hook-api", ":hook-core", ":hook-dsl", ":hook-testing", ":hook-ref-bridge").forEach { path ->
    project(path) {
        plugins.withId("java") {
            apply(plugin = "ru.vyarus.animalsniffer")
            dependencies.add("signature", androidApiSignature)
            extensions.configure<ru.vyarus.gradle.plugin.animalsniffer.AnimalSnifferExtension> {
                sourceSets = listOf(project(path).extensions.getByType<SourceSetContainer>()["main"])
                // invokeExact is signature-polymorphic: call sites never match the declared descriptor.
                if (path == ":hook-ref-bridge") ignore("java.lang.invoke.MethodHandle")
            }
        }
    }
}

apply(from = "gradle/api-tasks.gradle.kts")
apply(from = "gradle/publication.gradle.kts")
