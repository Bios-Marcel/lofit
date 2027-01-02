import com.android.build.api.artifact.ScopedArtifact
import com.android.build.api.variant.ScopedArtifacts
import com.android.tools.r8.tracereferences.TraceReferences
import com.android.tools.r8.tracereferences.TraceReferencesCommand
import com.android.tools.r8.tracereferences.TraceReferencesKeepRules

plugins {
    alias(libs.plugins.android.application)
}

val localVersion =
    providers
        .exec {
            commandLine(
                "git",
                "describe",
                "--tags",
                "--abbrev=0",
                "--match",
                "v[0-9]*.[0-9]*.[0-9]*",
                "--match",
                "[0-9]*.[0-9]*.[0-9]*",
            )
            isIgnoreExitValue = true
        }
        .standardOutput
        .asText
        .map { it.trim().removePrefix("v").ifEmpty { "1.0" } }

android {
    namespace = "lofit"

    // ABI splits affect every build type. Only opt in when packaging GitHub releases.
    val splitApksByAbi = providers.gradleProperty("splitApksByAbi").orNull.toBoolean()
    if (splitApksByAbi) {
        splits.abi {
            isEnable = true
            reset()
            include("arm64-v8a", "armeabi-v7a")
            isUniversalApk = false
        }
    }

    packaging.resources {
        merges += "META-INF/LICENSE.md"
        excludes += "META-INF/versions/9/OSGI-INF/MANIFEST.MF"
    }
    androidResources.noCompress += "zst"
    buildFeatures {
        buildConfig = true
    }
    compileSdk {
        version = release(37)
    }

    defaultConfig {
        applicationId = "lofit.app"
        minSdk = 34
        targetSdk = 37
        versionCode = providers.gradleProperty("versionCode").orElse("1").get().toInt()
        versionName = providers.gradleProperty("versionName").orElse(localVersion).get()

        testInstrumentationRunner = "lofit.LofitTestRunner"
    }

    val releaseKeystore = providers.environmentVariable("RELEASE_KEYSTORE_PATH").orNull
    if (releaseKeystore != null) {
        signingConfigs.create("release") {
            storeFile = file(releaseKeystore)
            storePassword = providers.environmentVariable("RELEASE_STORE_PASSWORD").get()
            keyAlias = providers.environmentVariable("RELEASE_KEY_ALIAS").get()
            keyPassword = providers.environmentVariable("RELEASE_KEY_PASSWORD").get()
        }
    }

    buildTypes {
        debug {
            if (!splitApksByAbi) ndk.abiFilters += setOf("arm64-v8a", "x86_64")
            applicationIdSuffix = ".test"
            buildConfigField("int", "MCP_PORT", "8765")
            enableUnitTestCoverage = true
        }
        release {
            if (!splitApksByAbi) ndk.abiFilters += "arm64-v8a"
            buildConfigField("int", "MCP_PORT", "8766")
            signingConfig =
                signingConfigs.getByName(if (releaseKeystore != null) "release" else "debug")
            optimization { enable = true }
        }
        create("optimized") {
            initWith(getByName("debug"))
            applicationIdSuffix = ".r8"
            enableAndroidTestCoverage = true
            optimization { enable = true }
            matchingFallbacks += "release"
        }
    }
    testBuildType = "optimized"
    sourceSets.getByName("optimized") {
        manifest.srcFile("src/debug/AndroidManifest.xml")
        kotlin.directories += "src/debug/java"
        res.directories += "src/debug/res"
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    testOptions {
        unitTests.isIncludeAndroidResources = true
    }
}

// R8 shrinks the app before it processes the separate instrumentation APK. Preserve the
// entry points that tests call directly, without keeping whole packages in either build.
abstract class TraceTestReferences : DefaultTask() {
    @get:Classpath abstract val appJars: ListProperty<RegularFile>
    @get:Classpath abstract val appDirs: ListProperty<Directory>
    @get:Classpath abstract val testJars: ListProperty<RegularFile>
    @get:Classpath abstract val testDirs: ListProperty<Directory>
    @get:Classpath abstract val bootClasspath: ListProperty<RegularFile>
    @get:OutputDirectory abstract val output: DirectoryProperty

    @TaskAction
    fun trace() {
        fun paths(jars: ListProperty<RegularFile>, dirs: ListProperty<Directory>) =
            jars.get().map { it.asFile.toPath() } +
                dirs.get().flatMap {
                    it.asFileTree
                        .matching { include("**/*.class") }
                        .files
                        .map { file -> file.toPath() }
                }

        val rules =
            TraceReferencesKeepRules.builder()
                .setOutputPath(output.file("test-api.keep").get().asFile.toPath())
                .build()
        TraceReferences.run(
            TraceReferencesCommand.builder()
                .addLibraryFiles(bootClasspath.get().map { it.asFile.toPath() })
                .addTargetFiles(paths(appJars, appDirs))
                .addSourceFiles(paths(testJars, testDirs))
                .setConsumer(rules)
                .build()
        )
    }
}

androidComponents {
    // Coverage otherwise makes the APK debuggable, disabling release-mode R8 optimizations.
    beforeVariants(selector().withBuildType("optimized")) {
        it.debuggable = false
    }
    onVariants(selector().withBuildType("optimized")) { variant ->
        check(variant.isMinifyEnabled && !variant.debuggable)
        val boot = sdkComponents.bootClasspath
        val trace =
            tasks.register<TraceTestReferences>("traceTestReferences") {
                bootClasspath.set(boot)
            }
        variant.artifacts
            .forScope(ScopedArtifacts.Scope.ALL)
            .use(trace)
            .toGet(
                ScopedArtifact.CLASSES,
                TraceTestReferences::appJars,
                TraceTestReferences::appDirs,
            )
        checkNotNull(variant.androidTest)
            .artifacts
            .forScope(ScopedArtifacts.Scope.ALL)
            .use(trace)
            .toGet(
                ScopedArtifact.CLASSES,
                TraceTestReferences::testJars,
                TraceTestReferences::testDirs,
            )
        checkNotNull(variant.sources.keepRules)
            .addGeneratedSourceDirectory(trace, TraceTestReferences::output)
    }
}

dependencies {
    constraints {
        implementation(libs.guava) { because("CVE-2026-102554 in Guava pulled in by CameraX") }
    }
    implementation(libs.bcpkix)
    implementation(libs.litert)
    implementation(libs.zip4j)
    implementation(libs.zstd) {
        artifact { type = "aar" }
    }
    implementation(libs.vosk.android)
    implementation(libs.mlkit.text)
    implementation(libs.androidx.appcompat)
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.camera.camera2)
    implementation(libs.androidx.camera.lifecycle)
    implementation(libs.androidx.camera.view)
    implementation(libs.material)
    implementation(libs.androidx.drawerlayout)
    implementation(libs.androidx.recyclerview)
    implementation(libs.androidx.viewpager)
    testImplementation(libs.junit)
    testImplementation(libs.json)
    androidTestImplementation(libs.androidx.espresso.core)
    androidTestImplementation(libs.androidx.junit)
}
