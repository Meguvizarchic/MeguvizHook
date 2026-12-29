import java.security.MessageDigest

plugins { id("com.android.application") }

val fixtureDex = providers.gradleProperty("fixtureDex").orNull ?: error("Set -PfixtureDex to the self-authored fixture classes.dex")
abstract class PrepareProbeDex : DefaultTask() {
    @get:InputFile @get:PathSensitive(PathSensitivity.NONE)
    abstract val sourceFile: RegularFileProperty
    @get:OutputDirectory abstract val outputDirectory: DirectoryProperty
    @TaskAction fun prepare() {
        val target = outputDirectory.file("bridge-fixture.dex").get().asFile
        target.parentFile.mkdirs()
        sourceFile.get().asFile.copyTo(target, overwrite = true)
    }
}
val prepareFixture = tasks.register<PrepareProbeDex>("prepareFixture") {
    sourceFile.set(file(fixtureDex))
    outputDirectory.set(layout.buildDirectory.dir("generated/fixture-assets"))
}

android {
    namespace = "io.github.jichuo1.meguviz.hook.dexconsumer.candidate120"
    enableKotlin = false
    compileSdk { version = release(37) { minorApiLevel = 2 } }
    buildToolsVersion = "37.0.0"
    defaultConfig {
        applicationId = "io.github.jichuo1.meguviz.hook.dexconsumer.candidate120"
        minSdk = 27
        targetSdk = 37
        versionCode = 120
        versionName = "1.2.0-candidate"
    }
    sourceSets.named("main") {
        java.srcDirs("../fixture", "../shared")
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    buildTypes.named("release") {
        isMinifyEnabled = true
        // This isolated fixture APK is installable; this key never signs any library publication.
        signingConfig = signingConfigs.getByName("debug")
        proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
    }
    lint { abortOnError = true }
}

androidComponents.onVariants { variant ->
    variant.sources.assets?.addGeneratedSourceDirectory(prepareFixture, PrepareProbeDex::outputDirectory)
}

dependencies {
    implementation(platform("io.github.jichuo1.meguviz:meguviz-bom:1.2.0"))
    implementation("io.github.jichuo1.meguviz.hook:hook-dex-bridge")
    implementation("io.github.jichuo1.meguviz.hook:hook-ref-bridge")
    // A fake explicitly checks the SDK contract; this app does not claim framework interception.
    implementation("io.github.jichuo1.meguviz.hook:hook-testing")
}

abstract class VerifyCandidateRuntime : DefaultTask() {
    @get:InputFiles @get:PathSensitive(PathSensitivity.NONE)
    abstract val runtimeFiles: ConfigurableFileCollection
    @get:Input abstract val expectedRefSha256: Property<String>
    @get:Input abstract val expectedHookCoreSha256: Property<String>
    @get:Input abstract val expectedDexBridgeSha256: Property<String>
    @get:OutputFile abstract val reportFile: RegularFileProperty
    @TaskAction fun verify() {
        val hashes = runtimeFiles.files.sortedBy { it.name }.associateWith { artifact ->
            MessageDigest.getInstance("SHA-256").digest(artifact.readBytes())
                .joinToString("") { "%02x".format(it.toInt() and 255) }
        }
        val ref = hashes.entries.single { it.key.name == "meguviz-ref-core-1.2.0.jar" }
        val expected = expectedRefSha256.get()
        check(expected.isEmpty() || ref.value == expected) { "Resolved Ref candidate does not match the selected SHA-256" }
        val core = hashes.entries.single { it.key.name == "hook-core-1.2.0.jar" }
        val bridge = hashes.entries.single { it.key.name == "hook-dex-bridge-1.2.0.aar" }
        check(expectedHookCoreSha256.get().isEmpty() || core.value == expectedHookCoreSha256.get()) { "Resolved Hook core candidate mismatch" }
        check(expectedDexBridgeSha256.get().isEmpty() || bridge.value == expectedDexBridgeSha256.get()) { "Resolved Dex bridge candidate mismatch" }
        val report = reportFile.get().asFile
        report.parentFile.mkdirs()
        report.writeText(hashes.entries.joinToString(",\n", "{\n", "\n}\n") { (file, hash) ->
            "  \"${file.name}\": \"$hash\""
        })
    }
}

tasks.register<VerifyCandidateRuntime>("verifyCandidateRuntime") {
    runtimeFiles.from(configurations.named("releaseRuntimeClasspath"))
    expectedRefSha256.set(providers.gradleProperty("expectedRefSha256").orElse(""))
    expectedHookCoreSha256.set(providers.gradleProperty("expectedHookCoreSha256").orElse(""))
    expectedDexBridgeSha256.set(providers.gradleProperty("expectedDexBridgeSha256").orElse(""))
    reportFile.set(layout.buildDirectory.file("reports/candidate-runtime.json"))
}
