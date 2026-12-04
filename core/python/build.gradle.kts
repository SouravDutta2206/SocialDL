import java.io.File

plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.ksp)
    alias(libs.plugins.hilt)
    alias(libs.plugins.chaquopy)
}

val pinnedPythonVersions: Map<String, String> = File(rootDir, "python/requirements.txt")
    .readLines()
    .map { it.trim() }
    .filter { it.isNotEmpty() && !it.startsWith("#") && "==" in it }
    .associate { line ->
        val (pkg, ver) = line.split("==", limit = 2)
        pkg.trim().lowercase() to ver.trim()
    }

val targetAbis = providers.gradleProperty("socialdl.abis")
    .orElse("arm64-v8a")
    .get()
    .split(",")
    .map { it.trim() }
    .filter { it.isNotEmpty() }

android {
    namespace = "com.socialdl.src.core.python"
    compileSdk = 35

    defaultConfig {
        minSdk = 24
        ndk {
            // Defaults to arm64-v8a for local builds; CI passes -Psocialdl.abis=<abi>
            // so each per-ABI release APK bundles only its own Chaquopy runtime.
            abiFilters += targetAbis
        }

        buildConfigField("String", "PYTHON_VERSION", "\"3.11\"")
        listOf(
            "yt-dlp" to "BUNDLED_YT_DLP_VERSION",
            "yt-dlp-ejs" to "BUNDLED_YT_DLP_EJS_VERSION",
            "gallery-dl" to "BUNDLED_GALLERY_DL_VERSION",
            "instaloader" to "BUNDLED_INSTALOADER_VERSION",
        ).forEach { (pkg, field) ->
            buildConfigField("String", field, "\"${pinnedPythonVersions[pkg] ?: "unknown"}\"")
        }
    }

    buildFeatures {
        buildConfig = true
    }

    compileOptions {

        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }
}

chaquopy {
    sourceSets {
        getByName("main") {
            srcDir(File(rootDir, "python/src/main/python"))
        }
    }

    defaultConfig {
        // Machine-specific interpreter path: -P property wins, then SOCIALDL_PYTHON.
        // Unset or missing file → Chaquopy falls back to `python` on PATH (CI).
        val configuredPython = providers.gradleProperty("socialdl.python.buildPython")
            .orElse(providers.environmentVariable("SOCIALDL_PYTHON"))
            .orNull
            ?.trim()
        if (!configuredPython.isNullOrBlank() && File(configuredPython).exists()) {
            buildPython(configuredPython)
        } else {
            logger.lifecycle("socialdl.python.buildPython not set; Chaquopy will use Python from PATH.")
        }
        version = "3.11"

        // Single source of truth for pip deps (R-E.3): the bridge module owns the pins.
        pip {
            File(rootDir, "python/requirements.txt")
                .readLines()
                .filter { it.isNotBlank() && !it.startsWith("#") }
                .forEach { install(it) }
        }
    }
}

dependencies {
    implementation(project(":core:common"))
    implementation(project(":core:model"))
    implementation(project(":core:network"))
    implementation(project(":core:settings"))

    implementation(libs.okhttp)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.kotlinx.coroutines.core)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.androidx.core.ktx)

    // Hilt
    implementation(libs.hilt.android)
    ksp(libs.hilt.android.compiler)

    // Testing
    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.mockwebserver)
}
