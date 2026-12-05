import org.gradle.api.DefaultTask
import org.gradle.api.file.DirectoryProperty
import org.gradle.api.file.RegularFileProperty
import org.gradle.api.provider.Property
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.InputFile
import org.gradle.api.tasks.Optional
import org.gradle.api.tasks.OutputDirectory
import org.gradle.api.tasks.Sync
import org.gradle.api.tasks.testing.Test
import org.gradle.api.tasks.TaskAction
import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import org.jetbrains.kotlin.gradle.plugin.mpp.TestExecutable
import org.jetbrains.kotlin.gradle.tasks.KotlinCompilationTask
import java.io.File
import java.util.Properties
import java.util.UUID


abstract class GenerateRuntimeConfigsTask : DefaultTask() {
    @get:OutputDirectory
    abstract val outputDir: DirectoryProperty

    @get:Optional
    @get:InputFile
    abstract val localPropertiesFile: RegularFileProperty

    @get:Input
    abstract val appVersionName: Property<String>

    @get:Input
    abstract val appVersionCode: Property<Int>

    @get:Input
    abstract val desktopAppVersionName: Property<String>

    @get:Input
    abstract val desktopAppVersionCode: Property<Int>

    @get:Input
    abstract val supabaseUrl: Property<String>

    @get:Input
    abstract val supabaseAnonKey: Property<String>

    @get:Input
    abstract val supabaseFallbackUrl: Property<String>

    @get:Input
    abstract val starlitServerUrl: Property<String>

    @get:Input
    abstract val sentryDsn: Property<String>

    @get:Input
    abstract val sentryDesktopDsn: Property<String>

    @get:Input
    abstract val sentryEnvironment: Property<String>

    @get:Input
    abstract val tmdbApiKey: Property<String>

    @get:Input
    abstract val traktClientId: Property<String>

    @get:Input
    abstract val traktRedirectUri: Property<String>

    @get:Input
    abstract val simklClientId: Property<String>

    @get:Input
    abstract val simklRedirectUri: Property<String>

    @get:Input
    abstract val simklAppName: Property<String>

    @get:Input
    abstract val mdbListClientId: Property<String>

    @TaskAction
    fun generate() {
        val props = Properties()
        localPropertiesFile.asFile.orNull?.takeIf { it.exists() }?.inputStream()?.use { props.load(it) }

        val outDir = outputDir.get().asFile
        outDir.resolve("com/nuvio/app/core/network").apply {
            mkdirs()
            resolve("SupabaseConfig.kt").writeText(
                """
                |package com.nuvio.app.core.network
                |
                |object SupabaseConfig {
                |    const val STARLIT_URL = "${starlitServerUrl.get()}"
                |    const val URL = "${supabaseUrl.get()}"
                |    const val ANON_KEY = "${supabaseAnonKey.get()}"
                |    const val FALLBACK_URL = "${supabaseFallbackUrl.get()}"
                |}
                """.trimMargin()
            )
        }

        outDir.resolve("com/nuvio/app/core/diagnostics").apply {
            mkdirs()
            resolve("SentryConfig.kt").writeText(
                """
                |package com.nuvio.app.core.diagnostics
                |
                |object SentryConfig {
                |    const val DSN = "${sentryDsn.get()}"
                |    const val DESKTOP_DSN = "${sentryDesktopDsn.get()}"
                |    const val ENVIRONMENT = "${sentryEnvironment.get()}"
                |}
                """.trimMargin()
            )
        }

        outDir.resolve("com/nuvio/app/features/tmdb").apply {
            mkdirs()
            resolve("TmdbConfig.kt").writeText(
                """
                |package com.nuvio.app.features.tmdb
                |
                |object TmdbConfig {
                |    const val API_KEY = "${tmdbApiKey.get()}"
                |}
                """.trimMargin()
            )
        }

        outDir.resolve("com/nuvio/app/features/trakt").apply {
            mkdirs()
            resolve("TraktConfig.kt").writeText(
                """
                |package com.nuvio.app.features.trakt
                |
                |object TraktConfig {
                |    const val CLIENT_ID = "${traktClientId.get()}"
                |    const val REDIRECT_URI = "${traktRedirectUri.get()}"
                |}
                """.trimMargin()
            )
        }

        outDir.resolve("com/nuvio/app/features/simkl").apply {
            mkdirs()
            resolve("SimklConfig.kt").writeText(
                """
                |package com.nuvio.app.features.simkl
                |
                |object SimklConfig {
                |    const val CLIENT_ID = "${simklClientId.get()}"
                |    const val REDIRECT_URI = "${simklRedirectUri.get()}"
                |    const val APP_NAME = "${simklAppName.get()}"
                |}
                """.trimMargin()
            )
        }

        outDir.resolve("com/nuvio/app/features/discordrpc").apply {
            mkdirs()
            resolve("DiscordConfig.kt").writeText(
                """
                |package com.nuvio.app.features.discordrpc
                |
                |object DiscordConfig {
                |    const val CLIENT_ID = "${props.getProperty("NUVIO_DISCORD_CLIENT_ID", "1538974392376369212")}" 
                |}
                """.trimMargin()
            )
        }

        outDir.resolve("com/nuvio/app/features/mdblist").apply {
            mkdirs()
            resolve("MdbListConfig.kt").writeText(
                """
                |package com.nuvio.app.features.mdblist
                |
                |object MdbListConfig {
                |    const val CLIENT_ID = "${mdbListClientId.get()}"
                |}
                """.trimMargin()
            )
        }

        outDir.resolve("com/nuvio/app/features/player/skip").apply {
            mkdirs()
            resolve("IntroDbConfig.kt").writeText(
                """
                |package com.nuvio.app.features.player.skip
                |
                |object IntroDbConfig {
                |    const val URL = "${props.getProperty("INTRODB_API_URL", "").ifBlank { "https://api.introdb.app" }}"
                |}
                """.trimMargin()
            )
        }

        outDir.resolve("com/nuvio/app/features/details").apply {
            mkdirs()
            resolve("ImdbEpisodeRatingsConfig.kt").writeText(
                """
                |package com.nuvio.app.features.details
                |
                |object ImdbEpisodeRatingsConfig {
                |    const val IMDB_RATINGS_API_BASE_URL = "${props.getProperty("IMDB_RATINGS_API_BASE_URL", "")}" 
                |    const val IMDB_TAPFRAME_API_BASE_URL = "${props.getProperty("IMDB_TAPFRAME_API_BASE_URL", "")}" 
                |}
                """.trimMargin()
            )
        }

        outDir.resolve("com/nuvio/app/features/debrid").apply {
            mkdirs()
            resolve("PremiumizeConfig.kt").writeText(
                """
                |package com.nuvio.app.features.debrid
                |
                |object PremiumizeConfig {
                |    const val CLIENT_ID = "${props.getProperty("PREMIUMIZE_CLIENT_ID", "")}"
                |}
                """.trimMargin()
            )
        }

        outDir.resolve("com/nuvio/app/core/build").apply {
            mkdirs()
            resolve("AppVersionConfig.kt").writeText(
                """
                |package com.nuvio.app.core.build
                |
                |object AppVersionConfig {
                |    const val VERSION_NAME = "${appVersionName.get()}"
                |    const val VERSION_CODE = ${appVersionCode.get()}
                |    const val DESKTOP_VERSION_NAME = "${desktopAppVersionName.get()}"
                |    const val DESKTOP_VERSION_CODE = ${desktopAppVersionCode.get()}
                |}
                """.trimMargin()
            )
        }

        outDir.resolve("com/nuvio/app/features/settings").apply {
            mkdirs()
            resolve("CommunityConfig.kt").writeText(
                """
                |package com.nuvio.app.features.settings
                |
                |object CommunityConfig {
                |    const val CONTRIBUTIONS_URL = "${props.getProperty("CONTRIBUTIONS_URL", "")}" 
                |    const val SUPPORTERS_WALL_URL = "${props.getProperty("SUPPORTERS_WALL_URL", "https://nuvio.tv/api/supporters/wall")}"
                |    const val DONATIONS_BASE_URL = "${props.getProperty("DONATIONS_BASE_URL", "")}" 
                |    const val DONATIONS_DONATE_URL = "${props.getProperty("DONATIONS_DONATE_URL", "")}" 
                |}
                """.trimMargin()
            )
        }
    }
}

plugins {
    alias(libs.plugins.kotlinMultiplatform)
    alias(libs.plugins.androidKotlinMultiplatformLibrary)
    alias(libs.plugins.composeMultiplatform)
    alias(libs.plugins.composeCompiler)
    alias(libs.plugins.kotlinxSerialization)
}

val supabaseProps = Properties().apply {
    val propsFile = rootProject.file("local.properties")
    if (propsFile.exists()) propsFile.inputStream().use { load(it) }
}

fun localOrEnvProperty(name: String): String? =
    (
        providers.gradleProperty(name).orNull
            ?: System.getenv(name)
            ?: supabaseProps.getProperty(name)
        )
        ?.trim()
        ?.takeIf { it.isNotBlank() }

val appVersionConfigFile = rootProject.file("androidApp/Configuration/Version.properties")
val appVersionProperties = Properties().apply {
    appVersionConfigFile.inputStream().use { load(it) }
}
val releaseAppVersionName = providers.gradleProperty("nuvio.app.versionName").orNull
    ?: appVersionProperties.getProperty("VERSION_NAME")
    ?: error("VERSION_NAME is missing from the Android version file")
val releaseAppVersionCode = (providers.gradleProperty("nuvio.app.versionCode").orNull
    ?: appVersionProperties.getProperty("VERSION_CODE"))?.toIntOrNull()
    ?: error("VERSION_CODE is missing or invalid in the Android version file")

val iosDistribution = (
    providers.gradleProperty("nuvio.ios.distribution").orNull
        ?: System.getenv("NUVIO_IOS_DISTRIBUTION")
        ?: supabaseProps.getProperty("NUVIO_IOS_DISTRIBUTION")
        ?: "appstore"
    ).trim().lowercase()
require(iosDistribution == "appstore" || iosDistribution == "full") {
    "nuvio.ios.distribution must be 'appstore' or 'full'."
}
val iosDistributionSourceDir = if (iosDistribution == "full") {
    "src/iosFull/kotlin"
} else {
    "src/iosAppStore/kotlin"
}
val iosFrameworkBundleId = "com.nuvio.media"
val nuvioEngineAppleFramework = rootProject.file(System.getenv("NUVIO_ENGINE_ROOT")?.takeIf { it.isNotBlank() } ?: "build/ios-dependencies/nuvio-engine").resolve("platform/apple/NuvioEngine.xcframework")
val isMacHost = System.getProperty("os.name").contains("mac", ignoreCase = true)
val fullCommonSourceDir = project.file("src/fullCommonMain/kotlin")
val generatedRuntimeConfigDir = layout.buildDirectory.dir("generated/runtime-config/kotlin")
val requestedGradleTasks = gradle.startParameter.taskNames.map { taskName ->
    taskName.substringAfterLast(':').lowercase()
}
val requestedAndroidDistributions = requestedGradleTasks.mapNotNull { taskName ->
    when {
        "playstore" in taskName -> "playstore"
        "full" in taskName -> "full"
        else -> null
    }
}.toSet()
require(requestedAndroidDistributions.size <= 1) {
    "Build Android full and playstore distributions separately, or set -Pnuvio.android.distribution=full|playstore."
}
val configuredAndroidDistribution = providers.gradleProperty("nuvio.android.distribution").orNull
    ?: supabaseProps.getProperty("NUVIO_ANDROID_DISTRIBUTION")
val isAmbiguousAndroidPackageTask = requestedGradleTasks.any { taskName ->
    taskName == "build" ||
        taskName.startsWith("assemble") ||
        taskName.startsWith("bundle")
} && requestedAndroidDistributions.isEmpty()
require(configuredAndroidDistribution != null || !isAmbiguousAndroidPackageTask) {
    "Set -Pnuvio.android.distribution=full|playstore for aggregate Android assemble/bundle tasks."
}
val androidDistribution = (
    configuredAndroidDistribution
        ?: requestedAndroidDistributions.singleOrNull()
        ?: "playstore"
    ).trim().lowercase()
require(androidDistribution == "playstore" || androidDistribution == "full") {
    "nuvio.android.distribution must be 'playstore' or 'full'."
}
val androidDistributionSourceDir = if (androidDistribution == "full") {
    "src/androidFull/kotlin"
} else {
    "src/androidPlaystore/kotlin"
}
val runtimeLocalProperties = Properties().apply {
    val file = rootProject.file("local.properties")
    if (file.exists()) {
        file.inputStream().use(::load)
    }
}

fun runtimeConfigValue(key: String, fallback: String = ""): String =
    runtimeLocalProperties.getProperty(key)?.trim()?.takeIf { it.isNotBlank() }
        ?: providers.environmentVariable(key).orNull?.trim()?.takeIf { it.isNotBlank() }
        ?: fallback

fun runtimeConfigBoolean(key: String, default: Boolean): Boolean =
    when (runtimeConfigValue(key).lowercase()) {
        "1", "true", "yes", "y", "on" -> true
        "0", "false", "no", "n", "off" -> false
        else -> default
    }

val accountServerDefaults = Properties().apply {
    val file = rootProject.file("composeApp/Configuration/AccountServer.properties")
    if (file.isFile) file.inputStream().use(::load)
}
val defaultAccountServerUrl = runtimeConfigValue(
    "STARLIT_OFFICIAL_SUPABASE_URL",
    accountServerDefaults.getProperty("URL").orEmpty(),
)
val defaultAccountServerKey = runtimeConfigValue(
    "STARLIT_OFFICIAL_SUPABASE_ANON_KEY",
    accountServerDefaults.getProperty("ANON_KEY").orEmpty(),
)
val configuredAccountServerUrl = runtimeConfigValue("NUVIO_SUPABASE_URL", defaultAccountServerUrl)
// A different backend must provide its own key; never pair it with Starlit's key.
val configuredAccountServerKey = runtimeConfigValue(
    "NUVIO_SUPABASE_ANON_KEY",
    if (configuredAccountServerUrl.trimEnd('/').equals(defaultAccountServerUrl.trimEnd('/'), ignoreCase = true)) defaultAccountServerKey else "",
)

val generateRuntimeConfigs = tasks.register<GenerateRuntimeConfigsTask>("generateRuntimeConfigs") {
    outputDir.set(generatedRuntimeConfigDir)
    if (rootProject.file("local.properties").exists()) {
        localPropertiesFile.set(rootProject.layout.projectDirectory.file("local.properties"))
    }
    appVersionName.set(releaseAppVersionName)
    appVersionCode.set(releaseAppVersionCode)
    desktopAppVersionName.set(releaseAppVersionName)
    desktopAppVersionCode.set(releaseAppVersionCode)
    starlitServerUrl.set(defaultAccountServerUrl)
    supabaseUrl.set(configuredAccountServerUrl)
    supabaseAnonKey.set(configuredAccountServerKey)
    supabaseFallbackUrl.set(runtimeConfigValue("NUVIO_SUPABASE_FALLBACK_URL"))
    sentryDsn.set(runtimeConfigValue("SENTRY_DSN"))
    sentryDesktopDsn.set(runtimeConfigValue("SENTRY_DESKTOP_DSN"))
    tmdbApiKey.set(runtimeConfigValue("TMDB_API_KEY"))
    traktClientId.set(runtimeConfigValue("TRAKT_CLIENT_ID"))
    // Leave blank until a production HTTPS app/universal link is verified on its domain.
    traktRedirectUri.set(runtimeConfigValue("TRAKT_REDIRECT_URI"))
    simklClientId.set(runtimeConfigValue("SIMKL_CLIENT_ID"))
    simklRedirectUri.set(runtimeConfigValue("SIMKL_REDIRECT_URI", "nuvio://auth/simkl"))
    simklAppName.set(runtimeConfigValue("SIMKL_APP_NAME", "nuvio"))
    mdbListClientId.set(runtimeConfigValue("MDBLIST_CLIENT_ID"))
    sentryEnvironment.set(
        when {
            requestedGradleTasks.any { "benchmark" in it } -> "benchmark"
            requestedGradleTasks.any { "debug" in it } -> "debug"
            else -> "production"
        }
    )
}

tasks.withType<KotlinCompilationTask<*>>().configureEach {
    dependsOn(generateRuntimeConfigs)
}

kotlin {
    android {
        namespace = "com.nuvio.app"
        compileSdk {
            version = release(libs.versions.android.compileSdk.get().toInt()) {
                minorApiLevel = libs.versions.android.compileSdkMinor.get().toInt()
            }
        }
        minSdk = libs.versions.android.minSdk.get().toInt()
        androidResources.enable = true
        withHostTest { isIncludeAndroidResources = true }

        compilerOptions {
            jvmTarget.set(JvmTarget.JVM_11)
        }
    }

    if (isMacHost) {
        val iosTargets = listOf(
            iosArm64(),
            iosSimulatorArm64()
        )

        iosTargets.forEach { iosTarget ->
            val nuvioEngineSlice = if (iosTarget.name == "iosArm64") {
                "ios-arm64"
            } else {
                "ios-arm64_x86_64-simulator"
            }
            val nuvioEngineSliceDirectory = nuvioEngineAppleFramework.resolve(nuvioEngineSlice)
            iosTarget.compilations.getByName("main") {
                cinterops {
                    create("commoncrypto") {
                        defFile(project.file("src/nativeInterop/cinterop/commoncrypto.def"))
                        compilerOpts("-I${project.projectDir}/src/nativeInterop/cinterop")
                    }
                    create("appicon") {
                        defFile(project.file("src/nativeInterop/cinterop/appicon.def"))
                        compilerOpts("-I${project.projectDir}/src/nativeInterop/cinterop")
                    }
                    if (iosDistribution == "full") {
                        check(nuvioEngineSliceDirectory.resolve("libCNuvioEngine.a").isFile) {
                            "Build the local Nuvio Engine Apple XCFramework before compiling iOS Full."
                        }
                        create("nuvioengine") {
                            defFile(project.file("src/nativeInterop/cinterop/nuvioengine.def"))
                            compilerOpts("-I${nuvioEngineSliceDirectory.resolve("Headers").absolutePath}")
                            extraOpts("-libraryPath", nuvioEngineSliceDirectory.absolutePath)
                        }
                    }
                    configureEach {
                        extraOpts("-Xccall-mode", "direct")
                    }
                }

                if (iosDistribution == "full") {
                    defaultSourceSet.kotlin.srcDir(fullCommonSourceDir)
                }
                defaultSourceSet.kotlin.srcDir(project.file(iosDistributionSourceDir))
                defaultSourceSet.dependencies {
                    implementation(libs.ktor.client.darwin)
                    if (iosDistribution == "full") {
                        implementation(libs.quickjs.kt)
                        implementation(libs.ksoup)
                    }
                }
            }

            iosTarget.binaries.framework {
                baseName = "ComposeApp"
                isStatic = true
                freeCompilerArgs += listOf("-Xbinary=bundleId=$iosFrameworkBundleId")
                if (iosDistribution == "full") {
                    linkerOpts(
                        "-lc++",
                        "-framework", "Security",
                        "-framework", "SystemConfiguration",
                        "-framework", "CoreFoundation",
                    )
                }
            }

            if (iosTarget.name == "iosSimulatorArm64") {
                val testEntitlements = project.file("src/iosTest/resources/keychain-test.entitlements")
                iosTarget.binaries.withType<TestExecutable>().configureEach {
                    linkerOpts("-sectcreate", "__TEXT", "__entitlements", testEntitlements.absolutePath)
                    linkTaskProvider.configure { inputs.file(testEntitlements) }
                }
            }
        }
    }

    sourceSets {
        val commonMain by getting {
            kotlin.srcDir(generatedRuntimeConfigDir)
        }
        androidMain {
            kotlin.srcDir("src/jvmSharedMain/kotlin")
            kotlin.srcDir(project.file(androidDistributionSourceDir))
            if (androidDistribution == "full") {
                kotlin.srcDir(fullCommonSourceDir)
            }

            dependencies {
                implementation(libs.compose.uiToolingPreview)
                implementation(libs.androidx.appcompat)
                implementation(libs.androidx.activity.compose)
                implementation("com.google.android.gms:play-services-code-scanner:16.1.0")
                // Encodes the TV/phone sign-in QR code (desktop already ships the same encoder).
                implementation("com.google.zxing:core:3.5.4")
                implementation("com.google.android.gms:play-services-cast-framework:23.0.0")
                implementation(libs.androidx.credentials.core)
                implementation(libs.androidx.credentials.play.services.auth)
                implementation(libs.androidx.core.splashscreen)
                implementation(libs.androidx.work.runtime)
                implementation(libs.coil.gif)
                implementation("androidx.recyclerview:recyclerview:1.4.0")
                implementation("com.squareup.okhttp3:okhttp:4.12.0")
                implementation("com.google.code.gson:gson:2.11.0")
                implementation("io.github.peerless2012:ass-media:0.5.1")
                implementation("io.github.peerless2012:ass-kt:0.5.1")
                implementation(libs.ktor.client.okhttp)
                implementation(libs.sentry.android)
                implementation(libs.androidx.media3.exoplayer.hls)
                implementation(libs.androidx.media3.exoplayer.dash)
                implementation(libs.androidx.media3.exoplayer.smoothstreaming)
                implementation(libs.androidx.media3.exoplayer.rtsp)
                implementation(libs.androidx.media3.datasource)
                implementation(libs.androidx.media3.datasource.okhttp)
                implementation(libs.androidx.media3.decoder)
                implementation(libs.androidx.media3.session)
                implementation(libs.androidx.media3.common)
                implementation(libs.androidx.media3.container)
                implementation(libs.androidx.media3.extractor)
                implementation(libs.mpv.android.lib)
                implementation(fileTree(mapOf("dir" to "libs", "include" to listOf("lib-*.aar"))))
                implementation(rootProject.extra["starlitAndroidEngine"] as FileCollection)
                if (androidDistribution == "full") {
                    implementation(files("libs/quickjs-kt-android-1.0.5-nuvio.aar"))
                    implementation(libs.ksoup)
                }
            }
        }
        val androidHostTest by getting {
            kotlin.srcDir("src/jvmSharedTest/kotlin")
            dependencies {
                implementation("org.robolectric:robolectric:4.16")
                implementation("androidx.compose.ui:ui-test-junit4:${libs.versions.composeMultiplatform.get()}")
                implementation("androidx.compose.ui:ui-test-manifest:${libs.versions.composeMultiplatform.get()}")
                implementation("androidx.work:work-testing:${libs.versions.androidx.work.get()}")
                implementation("com.squareup.okhttp3:mockwebserver:5.3.2")
            }
            if (androidDistribution == "full") {
                kotlin.srcDir(project.file("src/androidFullHostTest/kotlin"))
            }
        }
        commonMain.dependencies {
            implementation("io.coil-kt.coil3:coil-compose:${libs.versions.coil.get()}") {
                exclude(group = "org.jetbrains.skiko", module = "skiko")
            }
            implementation("io.coil-kt.coil3:coil-network-ktor3:${libs.versions.coil.get()}") {
                exclude(group = "org.jetbrains.skiko", module = "skiko")
            }
            implementation("io.coil-kt.coil3:coil-network-cache-control:${libs.versions.coil.get()}") {
                exclude(group = "org.jetbrains.skiko", module = "skiko")
            }
            implementation("io.coil-kt.coil3:coil-svg:${libs.versions.coil.get()}") {
                exclude(group = "org.jetbrains.skiko", module = "skiko")
            }
            implementation("dev.chrisbanes.haze:haze:1.7.2")
            implementation(libs.compose.runtime)
            implementation(libs.compose.foundation)
            implementation(libs.compose.material3)
            implementation(libs.compose.materialRipple)
            implementation(compose.materialIconsExtended)
            implementation(libs.compose.ui)
            implementation(libs.compose.components.resources)
            implementation(libs.compose.uiToolingPreview)
            implementation(libs.androidx.lifecycle.viewmodelCompose)
            implementation(libs.androidx.lifecycle.runtimeCompose)
            implementation(libs.androidx.savedstate)
            implementation(libs.androidx.savedstate.compose)
            implementation(libs.kotlinx.coroutines.core)
            implementation(libs.kotlinx.serialization.json)
            implementation(libs.kotlinx.atomicfu)
            implementation(libs.kmpalette.core)
            implementation(libs.androidx.navigation3.ui)
            implementation(libs.kermit)
            implementation(libs.supabase.postgrest)
            implementation(libs.supabase.auth)
            implementation(libs.supabase.functions)
            implementation(libs.supabase.storage)
            implementation(libs.reorderable)
        }
        commonTest.dependencies {
            implementation(libs.kotlin.test)
            implementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:${libs.versions.kotlinx.coroutines.get()}")
        }
    }
}

// Keep the installed changelog in sync with the release workflow's single source of notes.
val bundleReleaseNotes = tasks.register<Sync>("bundleReleaseNotes") {
    // customDirectory replaces the default directory, so retain all existing app resources too.
    from(layout.projectDirectory.dir("src/commonMain/composeResources"))
    from(rootProject.layout.projectDirectory.file("docs/RELEASE-NOTES.md")) { into("files") }
    into(layout.buildDirectory.dir("generated/changelogResources"))
}

compose.resources {
    customDirectory(
        sourceSetName = "commonMain",
        directoryProvider = bundleReleaseNotes.map { layout.buildDirectory.dir("generated/changelogResources").get() },
    )
}

tasks.withType<Test>().configureEach {
    // Robolectric runtime JAR downloads from repo1.maven.org are rate-limited on hosted CI.
    systemProperty("robolectric.dependency.repo.url", "https://repo.maven.apache.org/maven2")
    providers.environmentVariable("STARLIT_ROBOLECTRIC_MAVEN_LOCAL").orNull?.let {
        systemProperty("maven.repo.local", it)
    }
    // Tests may mutate account/download preferences. A fixed test-data
    // directory leaks fixtures into later runs and makes repeat executions fail.
    // Allocate a fresh task-owned directory before launching each test worker;
    // never point account-cleanup tests at the normal user profile.
    doFirst {
        val isolatedDataDir = temporaryDir.resolve("app-data-${UUID.randomUUID()}")
        check(isolatedDataDir.mkdirs() || isolatedDataDir.isDirectory) {
            "Unable to create isolated test storage"
        }
        systemProperty("nuvio.dataDir", isolatedDataDir.absolutePath)
    }
    systemProperty("nuvio.airingSmoke", providers.gradleProperty("nuvio.airingSmoke").orElse("false").get())
    systemProperty("nuvio.updateSmoke", providers.gradleProperty("nuvio.updateSmoke").orElse("false").get())
}

// Native Apple targets share the Darwin client.
configurations.matching { it.name == "iosMainImplementation" }.configureEach {
    project.dependencies.add(name, libs.ktor.client.darwin)
}

// Checked-in patched Media3 AARs own these classes, including on Android host tests.
configurations.configureEach {
    exclude(group = "androidx.media3", module = "media3-exoplayer")
    exclude(group = "androidx.media3", module = "media3-ui")
}
