import groovy.json.JsonOutput
import java.security.MessageDigest
import org.gradle.api.artifacts.component.ModuleComponentIdentifier
import org.gradle.api.artifacts.result.ResolvedDependencyResult

plugins { id("com.android.application") }

val fixtureDex = providers.gradleProperty("fixtureDex")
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
    // Leave the required @InputFile unset when absent. Gradle validates it only if this task runs.
    fixtureDex.orNull?.takeIf { it.isNotBlank() }?.let { sourceFile.set(file(it)) }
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
    @get:InputFiles @get:PathSensitive(PathSensitivity.NAME_ONLY)
    abstract val runtimeFiles: ConfigurableFileCollection
    @get:Input abstract val artifactIdentities: ListProperty<String>
    @get:Input abstract val selectedBoms: ListProperty<String>
    @get:Input abstract val expectedHashes: MapProperty<String, String>
    @get:Input abstract val strict: Property<Boolean>
    @get:Input abstract val metadataMode: Property<String>
    @get:OutputFile abstract val reportFile: RegularFileProperty

    private fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().buffered().use { input ->
            val buffer = ByteArray(32 * 1024)
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                digest.update(buffer, 0, count)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it.toInt() and 255) }
    }

    @TaskAction fun verify() {
        val files = runtimeFiles.files.sortedBy { it.name }
        val byName = files.associateBy { it.name }
        check(byName.size == files.size) {
            val duplicates = files.groupingBy { it.name }.eachCount().filterValues { it > 1 }.keys.sorted()
            "Duplicate runtime filenames: $duplicates"
        }
        val pins = expectedHashes.get()
        val strictMode = strict.get()
        val identities = artifactIdentities.get()
        val bom = "io.github.jichuo1.meguviz:meguviz-bom:1.2.0"
        val required = pins.keys.associateWith { gav ->
            val (_, module, version) = gav.split(':')
            val extension = if (module == "hook-dex-bridge" || module == "dexmeguviz-android") "aar" else "jar"
            "$module-$version.$extension"
        }
        if (strictMode) {
            check(required.size == 7 && required.values.toSet().size == 7) { "Invalid candidate artifact inventory" }
            check(selectedBoms.get() == listOf(bom)) { "Expected exactly one direct platform: $bom" }
            val expected = required.map { (gav, filename) -> "$gav|$filename" }.sorted()
            check(identities.sorted() == expected && byName.keys == required.values.toSet()) {
                val missing = expected - identities.toSet()
                val extra = identities - expected.toSet()
                val duplicates = identities.groupingBy { it }.eachCount().filterValues { it > 1 }.keys.sorted()
                "Candidate runtime mismatch: missing=$missing extra=$extra duplicates=$duplicates"
            }
        }
        val legacyFiles = setOf("meguviz-ref-core-1.2.0.jar", "hook-core-1.2.0.jar", "hook-dex-bridge-1.2.0.aar")
        val digestPattern = Regex("[0-9a-fA-F]{64}")
        for ((gav, pin) in pins) {
            if (strictMode || pin.isNotEmpty()) {
                check(pin.matches(digestPattern)) { "Missing or invalid SHA-256 for $gav" }
            }
        }
        val hashes = files.associate { it.name to sha256(it) }
        for ((gav, filename) in required) {
            val pin = pins.getValue(gav)
            val legacyRequired = filename in legacyFiles
            if (!strictMode && pin.isEmpty() && !legacyRequired) continue
            val actual = hashes[filename] ?: error("Missing candidate: $filename")
            if (strictMode || pin.isNotEmpty()) {
                check(identities.count { it == "$gav|$filename" } == 1) { "Wrong or ambiguous module for $filename" }
                check(actual.equals(pin, ignoreCase = true)) { "Resolved candidate SHA-256 mismatch: $gav" }
            }
        }
        val report = reportFile.get().asFile
        report.parentFile.mkdirs()
        // Keep the legacy filename -> digest format. Strict reports have a separate path and schema.
        val payload = if (strictMode) mapOf(
            "mode" to metadataMode.get(), "platform" to bom, "platformBytesVerified" to false,
            "artifacts" to required.toSortedMap().mapValues { (_, filename) ->
                mapOf("file" to filename, "sha256" to hashes.getValue(filename))
            }
        ) else hashes
        val json = JsonOutput.toJson(payload)
        report.writeText(JsonOutput.prettyPrint(json) + "\n")
        logger.lifecycle("Candidate runtime: strict=$strictMode, mode=${metadataMode.get()}, files=${files.size}")
    }
}

val strictRuntime = providers.gradleProperty("strictCandidateRuntime").map {
    it.toBooleanStrictOrNull() ?: error("strictCandidateRuntime must be true or false")
}.orElse(false)
val candidateMetadataMode = providers.gradleProperty("metadataMode").orElse("gradle")

tasks.register<VerifyCandidateRuntime>("verifyCandidateRuntime") {
    // Resolve the Android variant configuration only when this verification task is configured.
    val candidateRuntime = configurations.named("releaseRuntimeClasspath")
    val candidateArtifacts = candidateRuntime.flatMap { it.incoming.artifacts.resolvedArtifacts }
    val candidateRoot = candidateRuntime.flatMap { it.incoming.resolutionResult.rootComponent }
    runtimeFiles.from(candidateArtifacts.map { results -> results.map { it.file } })
    artifactIdentities.set(candidateArtifacts.map { results ->
        results.map { artifact ->
            val id = artifact.id.componentIdentifier as? ModuleComponentIdentifier
            if (id == null) "non-module|${artifact.file.name}"
            else "${id.group}:${id.module}:${id.version}|${artifact.file.name}"
        }.sorted()
    })
    selectedBoms.set(candidateRoot.map { root ->
        root.dependencies.filterIsInstance<ResolvedDependencyResult>()
            .mapNotNull { it.selected.id as? ModuleComponentIdentifier }
            .filter { it.group == "io.github.jichuo1.meguviz" && it.module == "meguviz-bom" }
            .map { "${it.group}:${it.module}:${it.version}" }
    })
    val hook = "io.github.jichuo1.meguviz.hook"
    val properties = mapOf(
        "io.github.jichuo1.meguviz:meguviz-ref-core:1.2.0" to "expectedRefSha256",
        "io.github.jichuo1.dexmeguviz:dexmeguviz-android:1.2.0" to "expectedDexAarSha256",
        "$hook:hook-api:1.2.0" to "expectedHookApiSha256",
        "$hook:hook-core:1.2.0" to "expectedHookCoreSha256",
        "$hook:hook-testing:1.2.0" to "expectedHookTestingSha256",
        "$hook:hook-ref-bridge:1.2.0" to "expectedRefBridgeSha256",
        "$hook:hook-dex-bridge:1.2.0" to "expectedDexBridgeSha256"
    )
    for ((gav, key) in properties) expectedHashes.put(gav, providers.gradleProperty(key).orElse(""))
    strict.set(strictRuntime)
    metadataMode.set(candidateMetadataMode)
    val name = if (strictRuntime.get()) "candidate-runtime-strict-${candidateMetadataMode.get()}.json" else "candidate-runtime.json"
    reportFile.set(layout.buildDirectory.file("reports/$name"))
    outputs.upToDateWhen { false }
}
