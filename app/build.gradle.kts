import java.security.MessageDigest
import java.util.HexFormat
import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
}

val localProperties = Properties().apply {
    val file = rootProject.file("local.properties")
    if (file.isFile) {
        file.inputStream().use(::load)
    }
}

fun signingValue(vararg keys: String): String? {
    for (key in keys) {
        providers.gradleProperty(key).orNull?.takeIf { it.isNotBlank() }?.let { return it }
        providers.environmentVariable(key).orNull?.takeIf { it.isNotBlank() }?.let { return it }
        localProperties.getProperty(key)?.takeIf { it.isNotBlank() }?.let { return it }
    }
    return null
}

val releaseStoreFile = signingValue(
    "airlyrics.release.storeFile",
    "AIRLYRICS_RELEASE_STORE_FILE",
    "RELEASE_STORE_FILE",
    "STORE_FILE",
)
val releaseStorePassword = signingValue(
    "airlyrics.release.storePassword",
    "AIRLYRICS_RELEASE_STORE_PASSWORD",
    "RELEASE_STORE_PASSWORD",
    "STORE_PASSWORD",
)
val releaseKeyAlias = signingValue(
    "airlyrics.release.keyAlias",
    "AIRLYRICS_RELEASE_KEY_ALIAS",
    "RELEASE_KEY_ALIAS",
    "KEY_ALIAS",
)
val releaseKeyPassword = signingValue(
    "airlyrics.release.keyPassword",
    "AIRLYRICS_RELEASE_KEY_PASSWORD",
    "RELEASE_KEY_PASSWORD",
    "KEY_PASSWORD",
)
val releaseSigningValues = listOf(
    releaseStoreFile,
    releaseStorePassword,
    releaseKeyAlias,
    releaseKeyPassword,
)
val hasReleaseSigning = releaseSigningValues.all { !it.isNullOrBlank() }
val hasPartialReleaseSigning = releaseSigningValues.any { !it.isNullOrBlank() } && !hasReleaseSigning
// Publishable client credential only. Never read the local smoke-test secret file.
val spicyClientKey = signingValue("airlyrics.spicy.clientKey", "AIRLYRICS_SPICY_CLIENT_KEY").orEmpty().trim()
if (spicyClientKey.isNotEmpty() && !Regex("sl_pk_[A-Za-z0-9_-]+").matches(spicyClientKey)) {
    throw GradleException("Spicy requires a publishable sl_pk_ client key; secret keys cannot be packaged.")
}

val buildX8664 = providers.gradleProperty("airlyrics.buildX86_64").orNull == "true"
// Keep the updater independent of signing so F-Droid can reproduce the GitHub APK.
val appUpdateInstallerOverride = providers.gradleProperty("airlyrics.enableAppUpdateInstaller").orNull?.let { it == "true" }
val appleLyricsAuditEnabled = providers.gradleProperty("airlyrics.enableAppleLyricsAudit").orNull == "true"
fun appUpdateInstallerEnabled(buildType: String?) =
    buildType != "benchmark" && (appUpdateInstallerOverride ?: (buildType == "release"))

fun releaseSigningStoreFile(path: String) = file(path).takeIf { it.isAbsolute } ?: rootProject.file(path)

fun isReleaseTaskName(name: String): Boolean {
    val simpleName = name.substringAfterLast(":")
    return simpleName.contains("Release", ignoreCase = true)
}

gradle.taskGraph.whenReady {
    val requiresReleaseSigning = allTasks.any { isReleaseTaskName(it.name) }

    if (requiresReleaseSigning && hasPartialReleaseSigning) {
        throw GradleException(
            "Incomplete release signing configuration. Please set all four values: " +
                "airlyrics.release.storeFile, airlyrics.release.storePassword, " +
                "airlyrics.release.keyAlias, airlyrics.release.keyPassword.",
        )
    }

    if (requiresReleaseSigning && hasReleaseSigning) {
        val resolvedStoreFile = releaseSigningStoreFile(releaseStoreFile!!)
        if (!resolvedStoreFile.isFile) {
            throw GradleException("Release keystore not found: ${resolvedStoreFile.absolutePath}")
        }
    }
}

android {
    namespace = "com.andsi.airlyrics"
    compileSdk = 37
    ndkVersion = "26.3.11579264"

    defaultConfig {
        applicationId = "com.andsi.airlyrics"
        buildConfigField("boolean", "APP_UPDATE_INSTALLER_ENABLED", appUpdateInstallerEnabled(null).toString())
        buildConfigField("String", "SPICY_CLIENT_KEY", "\"$spicyClientKey\"")
        minSdk = 26
        //noinspection OldTargetApi
        targetSdk = 36
        versionCode = 23
        versionName = "1.2.12"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"

        ndk {
            //noinspection ChromeOsAbiSupport
            abiFilters += listOf("arm64-v8a")
            if (buildX8664) {
                abiFilters += "x86_64"
            }
        }
    }

    signingConfigs {
        if (hasReleaseSigning) {
            create("release") {
                val resolvedStoreFile = releaseSigningStoreFile(releaseStoreFile!!)
                storeFile = resolvedStoreFile
                storePassword = releaseStorePassword!!
                keyAlias = releaseKeyAlias!!
                keyPassword = releaseKeyPassword!!
            }
        }
    }

    buildTypes {
        release {
            buildConfigField("boolean", "APP_UPDATE_INSTALLER_ENABLED", appUpdateInstallerEnabled("release").toString())
            isMinifyEnabled = true
            isShrinkResources = true
            if (hasReleaseSigning) {
                signingConfig = signingConfigs.getByName("release")
            }
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
        }
        create("benchmark") {
            initWith(getByName("release"))
            applicationIdSuffix = ".benchmark"
            signingConfig = signingConfigs.getByName("debug")
            buildConfigField("boolean", "APP_UPDATE_INSTALLER_ENABLED", appUpdateInstallerEnabled("benchmark").toString())
        }
    }
    buildFeatures {
        buildConfig = true
    }

    dependenciesInfo {
        // F-Droid rejects the Google Play SDK dependency metadata block as an
        // extra signing block. It is not needed for direct APK distribution.
        includeInApk = false
        includeInBundle = false
    }

    lint {
        error += "UnusedResources"
        disable += setOf(
            "OldTargetApi",
            "ChromeOsAbiSupport",
        )
    }

    @Suppress("UnstableApiUsage")
    bundle {
        language {
            // The app lets users switch language at runtime. Keep bundled
            // locale resources together instead of relying on Play language splits.
            enableSplit = false
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    testOptions {
        unitTests {
            isIncludeAndroidResources = true
            all { test ->
                val reportSuffix = when {
                    appleLyricsAuditEnabled -> "-apple-audit"
                    appUpdateInstallerOverride == true -> "-updater-enabled"
                    else -> null
                }
                if (reportSuffix != null) {
                    val reportName = test.name + reportSuffix
                    test.reports.html.outputLocation.set(layout.buildDirectory.dir("reports/tests/$reportName"))
                    test.reports.junitXml.outputLocation.set(layout.buildDirectory.dir("test-results/$reportName"))
                }
            }
        }
    }

    sourceSets {
        getByName("test") {
            resources.directories.add(rootProject.file("lyrics-core/testdata").path)
        }
    }
}

androidComponents {
    onVariants { variant ->
        if (appUpdateInstallerEnabled(variant.buildType)) {
            variant.sources.manifests.addStaticManifestFile("src/appUpdates/AndroidManifest.xml")
        }
    }
}

val ktlint = configurations.create("ktlint") {
    isCanBeConsumed = false
    attributes {
        attribute(Category.CATEGORY_ATTRIBUTE, objects.named(Category.LIBRARY))
        attribute(Usage.USAGE_ATTRIBUTE, objects.named(Usage.JAVA_RUNTIME))
        attribute(LibraryElements.LIBRARY_ELEMENTS_ATTRIBUTE, objects.named(LibraryElements.JAR))
        attribute(Bundling.BUNDLING_ATTRIBUTE, objects.named(Bundling.EXTERNAL))
    }
}

val kotlinQualityPatterns = listOf("app/src/**/*.kt", "app/src/**/*.kts", "*.gradle.kts", "app/*.gradle.kts")
val kotlinQualityFiles = rootProject.fileTree(rootDir) { include(kotlinQualityPatterns) }

fun JavaExec.configureKtlint() {
    group = "verification"
    classpath = ktlint
    mainClass.set("com.pinterest.ktlint.Main")
    workingDir = rootDir
    args("--relative")
}

val checkKotlinQuality = tasks.register<JavaExec>("checkKotlinQuality") {
    description = "Check Kotlin sources, tests and build scripts without changing them."
    configureKtlint()
    inputs.files(kotlinQualityFiles).withPathSensitivity(PathSensitivity.RELATIVE)
    inputs.file(rootProject.file(".editorconfig"))
    val baseline = rootProject.file("config/ktlint-baseline.xml")
    inputs.file(baseline)
    val report = layout.buildDirectory.file("reports/ktlint/checkstyle.xml")
    outputs.file(report)
    args("--baseline=$baseline", "--reporter=plain", "--reporter=checkstyle,output=${report.get().asFile.absolutePath}")
    args(kotlinQualityPatterns)
}

tasks.register<JavaExec>("formatKotlin") {
    description = "Format one Kotlin file specified by -PkotlinFile=<project-relative path>."
    configureKtlint()
    val target = providers.gradleProperty("kotlinFile").orNull?.let { rootProject.file(it) }
    val sources = kotlinQualityFiles
    doFirst {
        requireNotNull(target) { "Specify a Kotlin file with -PkotlinFile=<project-relative path>" }
        require(target in sources) { "File is outside the Kotlin quality check: $target" }
        args("--format", target.relativeTo(workingDir).invariantSeparatorsPath)
    }
}

tasks.withType<Test>().configureEach {
    dependsOn(checkKotlinQuality)
    maxHeapSize = "1g"
    if (!appleLyricsAuditEnabled) {
        exclude("com/andsi/airlyrics/lyrics/providers/AppleLyricsAuditTest.class")
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
    }
}

dependencies {
    ktlint(libs.ktlint.cli)
    implementation(libs.androidx.activity.ktx)
    implementation(libs.androidx.dynamicanimation)
    implementation(libs.androidx.appcompat)
    implementation(libs.androidx.core.ktx)
    implementation(libs.material)
    implementation(libs.re2j)
    implementation(libs.androidx.recyclerview)
    implementation(libs.androidx.viewpager2)
    implementation(libs.androidx.documentfile)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.viewmodel.ktx)

    testImplementation(libs.junit)
    testImplementation(libs.json)
    testImplementation(libs.androidx.test.core)
    testImplementation(libs.robolectric)
    testImplementation(libs.kotlinx.coroutines.test)
    androidTestImplementation(libs.androidx.test.core)
    androidTestImplementation(libs.androidx.test.junit)
    androidTestImplementation(libs.androidx.test.runner)
}

val lyricsCoreManifest = rootProject.layout.projectDirectory.file("lyrics-core/Cargo.toml")
val lyricsCoreDir = rootProject.layout.projectDirectory.dir("lyrics-core").asFile
val lyricsJniOutputDir = layout.projectDirectory.dir("src/main/jniLibs")
val rustFlagsSeparator = '\u001f'

fun normalizedUnixTimestamp(label: String, value: String?): String? {
    val timestamp = value?.trim()?.takeIf { it.isNotEmpty() } ?: return null
    if (timestamp.toLongOrNull()?.let { it >= 0 } != true) {
        throw GradleException("$label must be a non-negative Unix timestamp, but was: $timestamp")
    }
    return timestamp
}

fun gitCommitTimestamp(repositoryDir: File): String? = runCatching {
    val process = ProcessBuilder(
        "git",
        "-C",
        repositoryDir.absolutePath,
        "log",
        "-1",
        "--format=%ct",
    )
        .redirectError(ProcessBuilder.Redirect.DISCARD)
        .start()

    val timestamp = process.inputStream.bufferedReader().use { it.readText() }.trim()
    val exitCode = process.waitFor()
    timestamp.takeIf { exitCode == 0 && it.toLongOrNull()?.let { value -> value >= 0 } == true }
}.getOrNull()

fun resolvedEnvironmentPath(value: Any?, default: File, relativeTo: File): File {
    val configured = value?.toString()?.trim()?.takeIf { it.isNotEmpty() } ?: return default
    return File(configured).let { if (it.isAbsolute) it else File(relativeTo, configured) }
}

tasks.register<Exec>("buildRustLyrics") {
    group = "build"
    description = "Build the Rust NetEase lyric core for Android ABIs using cargo-ndk."

    // cargo-ndk runs `cargo metadata` from its working directory before passing
    // through cargo build arguments, so it must start inside the Rust crate.
    workingDir = lyricsCoreDir
    val perlWrapper = rootProject.file("scripts/openssl-perl.sh")
    val perl = providers.environmentVariable("OPENSSL_SRC_PERL")
        .orElse(providers.environmentVariable("PERL"))
        .orElse("perl")
    inputs.file(perlWrapper)
    inputs.property("opensslPerl", perl)

    doFirst {
        val manifest = lyricsCoreManifest.asFile
        if (!manifest.exists()) {
            throw GradleException("Missing Rust lyric core: ${manifest.absolutePath}")
        }

        // Prefer an explicitly supplied value, otherwise derive it from the exact
        // Git commit being built. Upstream and F-Droid therefore use the same
        // timestamp without a release-specific hard-coded metadata override.
        val sourceDateEpoch = normalizedUnixTimestamp(
            "airlyrics.sourceDateEpoch",
            providers.gradleProperty("airlyrics.sourceDateEpoch").orNull,
        ) ?: normalizedUnixTimestamp(
            "SOURCE_DATE_EPOCH",
            environment["SOURCE_DATE_EPOCH"]?.toString(),
        ) ?: gitCommitTimestamp(rootProject.projectDir)
        ?: throw GradleException(
            "Unable to determine SOURCE_DATE_EPOCH. Build from a Git checkout, " +
                "set SOURCE_DATE_EPOCH, or pass -Pairlyrics.sourceDateEpoch=<unix-seconds>.",
        )

        environment("SOURCE_DATE_EPOCH", sourceDateEpoch)
        environment("CARGO_INCREMENTAL", "0")

        val cargoHome = resolvedEnvironmentPath(
            environment["CARGO_HOME"],
            File(System.getProperty("user.home"), ".cargo"),
            lyricsCoreDir,
        )
        val rustupHome = resolvedEnvironmentPath(
            environment["RUSTUP_HOME"],
            File(System.getProperty("user.home"), ".rustup"),
            lyricsCoreDir,
        )
        val cargoRoot = resolvedEnvironmentPath(
            environment["CARGO_TARGET_DIR"],
            layout.buildDirectory.dir("cargo-target").get().asFile,
            lyricsCoreDir,
        ).canonicalFile

        // Cargo does not track the Configure wrapper. Keep its products out of the
        // original target directory, even when an external target root is supplied.
        val cargoTargetDir = if (File.separatorChar == '/') {
            val interpreter = if ('/' in perl.get()) {
                File(perl.get())
            } else {
                environment["PATH"].toString().split(File.pathSeparator)
                    .map { File(it, perl.get()) }
                    .firstOrNull { it.isFile && it.canExecute() }
            }
            require(interpreter != null && interpreter.isAbsolute && interpreter.canExecute()) {
                "OpenSSL requires an executable Perl interpreter"
            }
            require(perlWrapper.canExecute() && interpreter.canonicalFile != perlWrapper.canonicalFile) {
                "OpenSSL requires an executable wrapper and a separate Perl interpreter"
            }
            environment("AIRLYRICS_OPENSSL_PERL", interpreter.absolutePath)
            environment("OPENSSL_SRC_PERL", perlWrapper.absolutePath)
            val digest = MessageDigest.getInstance("SHA-256")
            digest.update(perlWrapper.readBytes())
            digest.update(interpreter.absolutePath.toByteArray())
            val key = HexFormat.of().formatHex(digest.digest(interpreter.readBytes()))
            cargoRoot.resolve("openssl-$key")
        } else {
            cargoRoot
        }

        // rustc and the linker also create scratch files outside CARGO_TARGET_DIR by default.
        val rustTempDir = cargoTargetDir.resolve("tmp")
        if (!rustTempDir.mkdirs() && !rustTempDir.isDirectory) {
            throw GradleException("Unable to create Rust temporary directory: ${rustTempDir.absolutePath}")
        }

        environment("CARGO_TARGET_DIR", cargoTargetDir.absolutePath)
        environment("TMPDIR", rustTempDir.absolutePath)
        environment("TMP", rustTempDir.absolutePath)
        environment("TEMP", rustTempDir.absolutePath)

        // Vendored static OpenSSL disables loadable engines and modules. Use its config
        // directory for those unused paths so libcrypto does not embed the Cargo target path.
        val opensslPathFlags = "-Wp,-UENGINESDIR,-DENGINESDIR=OPENSSLDIR " +
                "-Wp,-UMODULESDIR,-DMODULESDIR=OPENSSLDIR"
        val inheritedTargetCFlags = environment["TARGET_CFLAGS"]?.toString().orEmpty()
        environment("TARGET_CFLAGS", "$inheritedTargetCFlags $opensslPathFlags".trim())

        // rustc applies the last matching remap. Keep broad roots first and more
        // specific roots last so generated objects never retain machine paths.
        val pathRemaps = linkedMapOf(
            rootProject.projectDir.canonicalFile.path.replace(File.separatorChar, '/') to "/airlyrics",
            rustupHome.canonicalFile.path.replace(File.separatorChar, '/') to "/rustup-home",
            cargoHome.canonicalFile.path.replace(File.separatorChar, '/') to "/cargo-home",
            cargoTargetDir.canonicalFile.path.replace(File.separatorChar, '/') to "/cargo-target",
        )
        val remapFlags = pathRemaps.flatMap { (from, to) ->
            listOf("--remap-path-prefix", "$from=$to")
        }

        val inheritedRustFlags = environment["CARGO_ENCODED_RUSTFLAGS"]
            ?.toString()
            ?.split(rustFlagsSeparator)
            ?.filter { it.isNotEmpty() }
            ?: environment["RUSTFLAGS"]
                ?.toString()
                ?.split(Regex("\\s+"))
                ?.filter { it.isNotEmpty() }
                .orEmpty()

        environment(
            "CARGO_ENCODED_RUSTFLAGS",
            (inheritedRustFlags + remapFlags + "-Clink-arg=-Wl,--pack-dyn-relocs=android")
                .joinToString(rustFlagsSeparator.toString()),
        )
    }

    val rustAbiArgs = mutableListOf("-t", "arm64-v8a")

    if (buildX8664) {
        rustAbiArgs += listOf("-t", "x86_64")
    }

    val relativeJniOutputDir = lyricsCoreDir.toPath()
        .relativize(lyricsJniOutputDir.asFile.toPath())
        .toString()

    commandLine(
        listOf("cargo", "ndk") +
            rustAbiArgs +
            listOf(
                "-o", relativeJniOutputDir,
                "rustc",
                "--lib",
                "--crate-type", "cdylib",
                "--release",
                "--locked",
            ),
    )
}

tasks.named("preBuild") {
    if (providers.gradleProperty("airlyrics.skipRustBuild").orNull != "true") {
        dependsOn("buildRustLyrics")
    }
}

// Use the producing task's declared outputs so a stale/unrelated jar cannot satisfy the check.
val checkArchitecture = tasks.register<Exec>("checkArchitecture") {
    group = "verification"
    description = "Check source and compiled project dependencies against the architecture policy."
    val classTasks = listOf("bundleDebugClassesToCompileJar", "bundleBenchmarkClassesToCompileJar")
    dependsOn(classTasks)
    workingDir = rootProject.projectDir
    environment("JAVA_HOME", System.getProperty("java.home"))
    doFirst {
        commandLine(
            listOf("python3", "-B", "scripts/architecture/check.py", "--self-test", "--classes") +
                classTasks.flatMap { tasks.named(it).get().outputs.files.files }.map { it.absolutePath },
        )
    }
}
tasks.named("check") { dependsOn(checkArchitecture, checkKotlinQuality) }

abstract class WriteLyricsBenchmarkClasspath : DefaultTask() {
    @get:InputFiles
    @get:PathSensitive(PathSensitivity.ABSOLUTE)
    abstract val classpath: ConfigurableFileCollection

    @get:OutputFile
    abstract val outputFile: RegularFileProperty

    @TaskAction
    fun writeClasspath() {
        val destination = outputFile.get().asFile
        destination.parentFile.mkdirs()
        destination.writeText(
            groovy.json.JsonOutput.toJson(classpath.files.map { it.absolutePath }),
            Charsets.UTF_8,
        )
    }
}

val lyricsBenchmarkDependencies = providers.provider {
    configurations.getByName("debugUnitTestRuntimeClasspath").incoming.artifactView {
        componentFilter { component ->
            component is ModuleComponentIdentifier &&
                (
                    (component.group == "org.json" && component.module == "json") ||
                        (component.group == "org.jetbrains.kotlin" && component.module.startsWith("kotlin-stdlib"))
                )
        }
    }.files
}

tasks.register<WriteLyricsBenchmarkClasspath>("writeLyricsBenchmarkClasspath") {
    group = "verification"
    description = "Export app classes and resolved JVM dependencies for the lyrics benchmark."
    dependsOn("bundleDebugClassesToRuntimeJar")
    classpath.from(providers.provider { tasks.named("bundleDebugClassesToRuntimeJar").get().outputs.files })
    classpath.from(lyricsBenchmarkDependencies)
    outputFile.set(layout.buildDirectory.file("lyrics-benchmark/classpath.json"))
}
