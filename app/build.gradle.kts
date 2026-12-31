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

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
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
            enableAndroidTestCoverage = true
        }
        release {
            if (!splitApksByAbi) ndk.abiFilters += "arm64-v8a"
            buildConfigField("int", "MCP_PORT", "8766")
            signingConfig =
                signingConfigs.getByName(if (releaseKeystore != null) "release" else "debug")
            optimization {
                enable = true
                packageScope = setOf("androidx.**", "kotlinx.**")
            }
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    testOptions {
        unitTests.isIncludeAndroidResources = true
    }
}

dependencies {
    constraints {
        implementation(libs.guava) { because("CVE-2026-102554 in Guava pulled in by CameraX") }
    }
    implementation(libs.bcpkix)
    implementation(libs.litert)
    implementation(libs.zip4j)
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
