plugins { `java-library` }

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
    withSourcesJar()
}

tasks.withType<JavaCompile>().configureEach {
    options.encoding = "UTF-8"
    options.compilerArgs.addAll(listOf("-Xlint:all", "-Xlint:-options", "-Werror"))
}

dependencies {
    api(project(":hook-core"))
    api(libs.meguviz.ref.core)
    testImplementation(project(":hook-testing"))
    testImplementation(libs.junit)
}

// The bridge is built against Ref 1.2, but consumers may still run it on the published Ref 1.0,
// which has no interruption-origin API. The same compiled tests run once more with Ref 1.0.0 on
// the runtime classpath, so the fail-closed path stays pinned and any accidental link against a
// Ref 1.2-only member fails here instead of in a consumer.
val legacyRefCompatibility = "*.RefWaiterPolicyOldCompatibilityTest"
val legacyRefRuntime = configurations.create("legacyRefRuntime") {
    isCanBeConsumed = false
    isTransitive = false
}
dependencies { legacyRefRuntime(libs.meguviz.ref.core.legacy) }

tasks.test { filter { excludeTestsMatching(legacyRefCompatibility) } }

val legacyRefTest = tasks.register<Test>("legacyRefTest") {
    description = "Runs the Ref 1.0 compatibility contract against meguviz-ref-core 1.0.0."
    group = "verification"
    val test = sourceSets.test.get()
    testClassesDirs = test.output.classesDirs
    classpath = legacyRefRuntime + test.runtimeClasspath.filter { !it.name.startsWith("meguviz-ref-core-") }
    filter { includeTestsMatching(legacyRefCompatibility) }
}
tasks.check { dependsOn(legacyRefTest) }
