plugins { alias(libs.plugins.android.library) }

abstract class PrepareDexBridgeLegalResources : DefaultTask() {
    @get:InputFiles @get:PathSensitive(PathSensitivity.NONE)
    abstract val legalFiles: ConfigurableFileCollection
    @get:OutputDirectory abstract val outputDirectory: DirectoryProperty
    @TaskAction fun prepare() {
        val target = outputDirectory.dir("META-INF").get().asFile
        target.mkdirs()
        legalFiles.files.forEach { it.copyTo(target.resolve("${it.name}-MeguvizHook-hook-dex-bridge"), overwrite = true) }
    }
}

val legalResources = tasks.register<PrepareDexBridgeLegalResources>("prepareLegalResources") {
    legalFiles.from(rootProject.file("LICENSE"), rootProject.file("LICENSE-APACHENC"), rootProject.file("NOTICE"))
    outputDirectory.set(layout.buildDirectory.dir("generated/meguvizLegal"))
}

android {
    namespace = "io.github.jichuo1.meguviz.hook.dex"
    enableKotlin = false
    compileSdk {
        version = release(providers.gradleProperty("project.android.compileSdk").get().toInt()) { minorApiLevel = 2 }
    }
    buildToolsVersion = "37.0.0"
    defaultConfig {
        minSdk = providers.gradleProperty("project.android.minSdk").get().toInt()
        consumerProguardFiles("consumer-rules.pro")
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    publishing { singleVariant("release") { withSourcesJar() } }
}

androidComponents.onVariants { variant ->
    variant.sources.resources?.addGeneratedSourceDirectory(legalResources, PrepareDexBridgeLegalResources::outputDirectory)
}

tasks.withType<JavaCompile>().configureEach {
    options.encoding = "UTF-8"
    options.compilerArgs.addAll(listOf("-Xlint:all", "-Xlint:-options", "-Werror"))
}

tasks.register<Javadoc>("centralJavadoc") {
    source(fileTree("src/main/java") { include("**/*.java") })
    val releaseCompile = tasks.named<JavaCompile>("compileReleaseJavaWithJavac")
    dependsOn(releaseCompile)
    classpath = files(androidComponents.sdkComponents.bootClasspath) + releaseCompile.get().classpath
}

dependencies {
    api(project(":hook-core"))
    api(libs.meguviz.ref.core)
    api(libs.dexmeguviz.android)
    testImplementation(libs.junit)
    testImplementation(project(":hook-testing"))
}
