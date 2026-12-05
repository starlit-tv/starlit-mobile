import java.security.MessageDigest
import java.util.Properties

plugins {
    // this is necessary to avoid the plugins to be loaded multiple times
    // in each subproject's classloader
    alias(libs.plugins.androidApplication) apply false
    alias(libs.plugins.androidLibrary) apply false
    alias(libs.plugins.androidKotlinMultiplatformLibrary) apply false
    alias(libs.plugins.composeMultiplatform) apply false
    alias(libs.plugins.composeCompiler) apply false
    alias(libs.plugins.kotlinMultiplatform) apply false
    alias(libs.plugins.sentry.android.gradle) apply false
}

val starlitEnginePin = layout.projectDirectory.file("gradle/starlit-android-engine.properties")
val starlitEngineDir = layout.projectDirectory.dir("build/starlit-android-engine")
val starlitEngineAar = starlitEngineDir.file("starlit-engine.aar")
val starlitEngineManifest = starlitEngineDir.file("manifest.properties")

val verifyStarlitAndroidEngine = tasks.register("verifyStarlitAndroidEngine") {
    group = "verification"
    description = "Checks the Android engine source pin and AAR digest before compilation"
    inputs.files(starlitEnginePin, starlitEngineAar, starlitEngineManifest)
    doLast {
        check(starlitEngineAar.asFile.isFile && starlitEngineManifest.asFile.isFile) {
            "Prepare the pinned Starlit Android Engine first (see docs/ANDROID.md)."
        }
        fun properties(file: File) = Properties().apply { file.inputStream().use { load(it) } }
        val pin = properties(starlitEnginePin.asFile)
        val manifest = properties(starlitEngineManifest.asFile)
        for (key in listOf("revision", "version")) {
            check(pin.getProperty(key) == manifest.getProperty(key)) {
                "Starlit Engine $key does not match the reviewed pin"
            }
        }
        val digest = MessageDigest.getInstance("SHA-256")
        starlitEngineAar.asFile.inputStream().use { input ->
            val buffer = ByteArray(64 * 1024)
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                digest.update(buffer, 0, count)
            }
        }
        val actual = digest.digest().joinToString("") { "%02x".format(it) }
        check(actual == manifest.getProperty("sha256")) { "Starlit Engine AAR SHA-256 mismatch" }
    }
}

extra["starlitAndroidEngine"] = files(starlitEngineAar).builtBy(verifyStarlitAndroidEngine)
