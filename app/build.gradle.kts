plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.ksp)
    alias(libs.plugins.hilt)
}

val targetAbis = providers.gradleProperty("socialdl.abis")
    .orElse("arm64-v8a")
    .get()
    .split(",")
    .map { it.trim() }
    .filter { it.isNotEmpty() }

android {
    namespace = "com.socialdl.src"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.socialdl.src"
        minSdk = 24
        targetSdk = 35
        versionCode = providers.gradleProperty("socialdl.versionCode")
            .map(String::toInt)
            .orElse(1)
            .get()
        versionName = providers.gradleProperty("socialdl.versionName")
            .orElse("1.0.0")
            .get()

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"

        ndk {
            // Defaults to arm64-v8a for local builds; CI passes -Psocialdl.abis=<abi>
            // to compile one standalone release APK per ABI.
            abiFilters += targetAbis
        }
    }

    signingConfigs {
        val storeFilePath = providers.gradleProperty("socialdl.signing.storeFile")
            .orElse(providers.environmentVariable("SOCIALDL_KEYSTORE_PATH"))
            .orNull
            ?.takeIf { it.isNotBlank() }
        val storePasswordVal = providers.gradleProperty("socialdl.signing.storePassword")
            .orElse(providers.environmentVariable("SOCIALDL_KEYSTORE_PASSWORD"))
            .orNull
        val keyAliasVal = providers.gradleProperty("socialdl.signing.keyAlias")
            .orElse(providers.environmentVariable("SOCIALDL_KEY_ALIAS"))
            .orNull
        val keyPasswordVal = providers.gradleProperty("socialdl.signing.keyPassword")
            .orElse(providers.environmentVariable("SOCIALDL_KEY_PASSWORD"))
            .orNull

        if (storeFilePath != null && storePasswordVal != null && keyAliasVal != null && keyPasswordVal != null) {
            create("release") {
                storeFile = file(storeFilePath)
                storePassword = storePasswordVal
                keyAlias = keyAliasVal
                keyPassword = keyPasswordVal
            }
        }
    }

    buildTypes {

        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
            signingConfigs.findByName("release")?.let { signingConfig = it }
        }
        debug {
            isMinifyEnabled = false
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    packaging {
        jniLibs {
            useLegacyPackaging = true
        }
    }
}


dependencies {
    // Core modules
    implementation(project(":core:common"))
    implementation(project(":core:model"))
    implementation(project(":core:ui"))
    implementation(project(":core:settings"))
    implementation(project(":core:cookies"))
    implementation(project(":core:python"))
    implementation(project(":core:network"))
    implementation(project(":core:database"))
    implementation(project(":core:download"))
    implementation(project(":core:ffmpeg"))
    implementation(project(":core:node"))


    // Extraction modules
    implementation(project(":extraction:api"))
    implementation(project(":extraction:youtube"))
    implementation(project(":extraction:instagram"))
    implementation(project(":extraction:twitter"))
    implementation(project(":extraction:threads"))

    // Feature modules
    implementation(project(":feature:home"))
    implementation(project(":feature:downloads"))
    implementation(project(":feature:settings"))

    // AndroidX & Material
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.appcompat)
    implementation(libs.androidx.activity.compose)
    implementation(libs.material)
    implementation(libs.lifecycle.runtime.ktx)

    // Compose (UI, Material3 and icons are exposed as `api` by :core:ui)
    implementation(platform(libs.compose.bom))
    debugImplementation(libs.compose.ui.tooling)
    implementation(libs.compose.ui.tooling.preview)

    // Navigation
    implementation(libs.navigation.compose)

    // Hilt
    implementation(libs.hilt.android)
    ksp(libs.hilt.android.compiler)
    implementation(libs.hilt.navigation.compose)
    implementation(libs.workmanager.runtime.ktx)
    implementation(libs.workmanager.hilt)
    ksp(libs.androidx.hilt.compiler)


    // Testing
    testImplementation(libs.junit)
    androidTestImplementation(libs.androidx.test.ext.junit)
    androidTestImplementation(libs.androidx.test.runner)
}