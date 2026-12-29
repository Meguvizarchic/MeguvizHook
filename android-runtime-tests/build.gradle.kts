plugins { alias(libs.plugins.android.library) }

// Runs the existing JVM contract tests on a real Android runtime. Test-only: never published, and an
// emulator has no Xposed framework, so this says nothing about real method interception or speed.
val sharedTests = listOf("hook-core", "hook-testing", "hook-ref-bridge")

val jvmOnlySources = listOf(
    // Start a child JVM or read java.lang.management.
    "**/LifecycleLockRegressionTest.java",
    "**/PreparedTokenMonitorTest.java",
    "**/PreparedTokenCommitFixture.java",
    "**/RefBridgeBatchProbe.java",
    // Define JVM bytecode at run time or read .class resources; an APK only contains dex.
    "**/InheritedShadowLoaderTest.java",
    "**/MissingSignatureDependencyTest.java",
    "**/PreparedRealRefCloseTest.java",
    "**/PreparedRealRefSmokeTest.java",
    "**/SyntheticConstructorTest.java",
    // Documents desktop JVM access checks only.
    "**/CustomScopeAccessPolicyTest.java",
    // Needs Ref 1.0 on the classpath; see hook-ref-bridge legacyRefTest.
    "**/RefWaiterPolicyOldCompatibilityTest.java",
)

// Single methods that define JVM bytecode at run time; the rest of their classes still runs.
val jvmOnlyMethods = listOf(
    "InstallContractTest#sameClassNameInDifferentLoadersBindsDifferentMembers",
    "CloseDiagnosticFormattingTest#malformedGenericSignatureDoesNotInterruptMultiTargetClose",
).map { "io.github.jichuo1.meguviz.hook.testing.conformance.$it" }

android {
    namespace = "io.github.jichuo1.meguviz.hook.runtimetests"
    enableKotlin = false
    compileSdk {
        version = release(providers.gradleProperty("project.android.compileSdk").get().toInt()) { minorApiLevel = 2 }
    }
    buildToolsVersion = "37.0.0"
    defaultConfig {
        minSdk = providers.gradleProperty("project.android.minSdk").get().toInt()
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        testInstrumentationRunnerArguments["notClass"] = jvmOnlyMethods.joinToString(",")
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    sourceSets.named("androidTest") {
        sharedTests.forEach { java.directories.add(rootProject.file("$it/src/test/java").path) }
    }
}

tasks.withType<JavaCompile>().configureEach {
    options.encoding = "UTF-8"
    if (name.endsWith("AndroidTestJavaWithJavac")) exclude(jvmOnlySources)
}

dependencies {
    androidTestImplementation(project(":hook-testing"))
    androidTestImplementation(project(":hook-ref-bridge"))
    androidTestImplementation(libs.junit)
    androidTestImplementation(libs.androidx.test.runner)
}
