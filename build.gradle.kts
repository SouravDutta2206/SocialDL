import com.android.build.api.dsl.CommonExtension

// Top-level build file where you can add configuration options common to all sub-projects/modules.
plugins {
    alias(libs.plugins.android.application) apply false
    alias(libs.plugins.android.library) apply false
    alias(libs.plugins.kotlin.android) apply false
    alias(libs.plugins.kotlin.compose) apply false
    alias(libs.plugins.kotlin.serialization) apply false
    alias(libs.plugins.ksp) apply false
    alias(libs.plugins.hilt) apply false
    alias(libs.plugins.chaquopy) apply false
    alias(libs.plugins.room) apply false
}

// Optional external test suite repository (e.g. -Psocialdl.testsDir=../SocialDL-tests
// or SOCIALDL_TESTS_DIR=/path/to/SocialDL-tests).
// When unset, no external test sources are attached so normal builds stay clean.
val externalTestsDir: File? = providers.gradleProperty("socialdl.testsDir")
    .orElse(providers.environmentVariable("SOCIALDL_TESTS_DIR"))
    .orNull
    ?.takeIf { it.isNotBlank() }
    ?.let { rootProject.file(it) }

if (externalTestsDir != null) {
    require(externalTestsDir.isDirectory) {
        "External tests directory does not exist: ${externalTestsDir.absolutePath}"
    }

    subprojects {
        val relativeModulePath = projectDir.relativeTo(rootProject.projectDir).path
        val moduleTestsRoot = File(externalTestsDir, relativeModulePath)

        val attachExternalTestSources: (Plugin<*>) -> Unit = {
            extensions.findByType(CommonExtension::class.java)?.apply {
                listOf("test", "androidTest").forEach { setName ->
                    val srcBase = File(moduleTestsRoot, "src/$setName")
                    if (srcBase.isDirectory) {
                        sourceSets.findByName(setName)?.apply {
                            val ktDir = File(srcBase, "kotlin")
                            val javaDir = File(srcBase, "java")
                            val resDir = File(srcBase, "resources")
                            val assetsDir = File(srcBase, "assets")
                            // AGP 8.x + kotlin-android reads Kotlin sources from AndroidSourceSet.java
                            if (ktDir.isDirectory) java.srcDir(ktDir)
                            if (javaDir.isDirectory) java.srcDir(javaDir)
                            if (resDir.isDirectory) resources.srcDir(resDir)
                            if (assetsDir.isDirectory) assets.srcDir(assetsDir)
                        }
                    }
                }
            }
        }

        plugins.withId("com.android.application", attachExternalTestSources)
        plugins.withId("com.android.library", attachExternalTestSources)
    }
}
