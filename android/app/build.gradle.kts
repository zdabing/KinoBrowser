import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
    id("org.jetbrains.kotlin.plugin.serialization")
}

val versionProps = Properties().apply {
    val file = rootProject.file("version.properties")
    if (file.exists()) {
        file.inputStream().use { load(it) }
    }
}
val versionMajor = versionProps.getProperty("VERSION_MAJOR", "0").trim().ifEmpty { "0" }
val versionMinor = versionProps.getProperty("VERSION_MINOR", "2").trim().ifEmpty { "2" }
val versionPatch = versionProps.getProperty("VERSION_PATCH", "0").trim().ifEmpty { "0" }
val baseSemanticVersion = "$versionMajor.$versionMinor.$versionPatch"

val computedVersionCode: Int =
    (project.findProperty("appVersionCode") as? String)?.trim()?.toIntOrNull()
        ?: (System.currentTimeMillis() / 10_000L).toInt().coerceAtLeast(1)

val gitShortSha: String = providers.exec {
    commandLine("git", "rev-parse", "--short=7", "HEAD")
    isIgnoreExitValue = true
}.standardOutput.asText.orNull?.trim().orEmpty().ifBlank { "dev" }

val ciRunNumber = System.getenv("GITHUB_RUN_NUMBER")?.trim().orEmpty()
val computedVersionName: String =
    (project.findProperty("appVersionName") as? String)?.trim()?.takeIf { it.isNotEmpty() }
        ?: if (ciRunNumber.isNotEmpty()) {
            "$baseSemanticVersion.$ciRunNumber"
        } else {
            val stamp = SimpleDateFormat("yyMMdd.HHmm", Locale.US).format(Date())
            "$baseSemanticVersion-$stamp"
        }

base {
    archivesName.set("KinoBrowser-v$computedVersionName")
}

android {
    namespace = "com.zweb.browser"
    compileSdk = 37

    defaultConfig {
        applicationId = "com.zweb.browser"
        minSdk = 26
        targetSdk = 35
        versionCode = computedVersionCode
        versionName = computedVersionName
        buildConfigField("String", "GIT_SHA", "\"$gitShortSha\"")
        ndk {
            abiFilters += listOf("arm64-v8a")
        }
    }

    androidResources {
        localeFilters += listOf("zh", "zh-rCN", "en")
    }

    packaging {
        jniLibs {
            // Compress native .so libraries in the APK (FFmpeg, Cronet, zbrowser_core)
            useLegacyPackaging = true
        }
        resources {
            excludes += setOf(
                "/META-INF/{AL2.0,LGPL2.1}",
                "/META-INF/LICENSE*",
                "/META-INF/NOTICE*",
                "/META-INF/DEPENDENCIES",
                "DebugProbesKt.bin",
                "kotlin-tooling-metadata.json",
            )
        }
    }

    signingConfigs {
        create("release") {
            val storePath = (project.findProperty("KINO_RELEASE_STORE_FILE") as? String)?.trim()
                ?: System.getenv("KINO_RELEASE_STORE_FILE")?.trim().orEmpty()
            val storePass = (project.findProperty("KINO_RELEASE_STORE_PASSWORD") as? String)
                ?: System.getenv("KINO_RELEASE_STORE_PASSWORD").orEmpty()
            val alias = (project.findProperty("KINO_RELEASE_KEY_ALIAS") as? String)?.trim()
                ?: System.getenv("KINO_RELEASE_KEY_ALIAS")?.trim().orEmpty()
            val keyPass = (project.findProperty("KINO_RELEASE_KEY_PASSWORD") as? String)
                ?: System.getenv("KINO_RELEASE_KEY_PASSWORD").orEmpty()
            if (storePath.isNotEmpty() && file(storePath).exists() &&
                storePass.isNotEmpty() && alias.isNotEmpty() && keyPass.isNotEmpty()
            ) {
                storeFile = file(storePath)
                storePassword = storePass
                keyAlias = alias
                keyPassword = keyPass
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            val relConfig = signingConfigs.getByName("release")
            val allowDebugFallback =
                (project.findProperty("allowDebugReleaseSigning") as? String)?.toBoolean() == true
            signingConfig = if (relConfig.storeFile != null) {
                relConfig
            } else if (allowDebugFallback) {
                signingConfigs.getByName("debug")
            } else {
                null
            }
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
        }
    }

    gradle.taskGraph.whenReady {
        val runningReleaseTask = allTasks.any { task ->
            task.project == project &&
                (task.name.contains("assembleRelease", ignoreCase = true) ||
                    task.name.contains("bundleRelease", ignoreCase = true) ||
                    task.name.contains("packageRelease", ignoreCase = true))
        }
        val relStore = android.signingConfigs.getByName("release").storeFile
        val allowDebugFallback =
            (project.findProperty("allowDebugReleaseSigning") as? String)?.toBoolean() == true
        if (runningReleaseTask && relStore == null && !allowDebugFallback) {
            throw org.gradle.api.GradleException(
                "Release build requires release signing keystore (KINO_RELEASE_STORE_FILE, " +
                    "KINO_RELEASE_STORE_PASSWORD, KINO_RELEASE_KEY_ALIAS, KINO_RELEASE_KEY_PASSWORD) " +
                    "or explicit -PallowDebugReleaseSigning=true for unsigned/CI PR builds."
            )
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    buildFeatures {
        compose = true
        buildConfig = true
    }

    testOptions {
        unitTests.isReturnDefaultValues = true
    }

    sourceSets {
        getByName("main") {
            kotlin.directories.add("build/generated/source/uniffi")
        }
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
    }
}

dependencies {
    val composeBom = platform("androidx.compose:compose-bom:2026.11.01")
    implementation(composeBom)
    implementation("androidx.activity:activity-compose:1.13.0")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("androidx.compose.material3:material3")

    implementation("androidx.core:core-ktx:1.19.1")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.11.1")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.11.1")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.11.1")
    implementation("androidx.datastore:datastore-preferences:1.3.0")
    implementation("androidx.webkit:webkit:1.18.0")

    // Bundled Chromium native networking stack (QUIC / HTTP3 / Brotli / Chrome TLS fingerprint)
    implementation("org.chromium.net:cronet-embedded:143.7445.0")

    // Single native playback engine: AndroidX Media3 (ExoPlayer)
    val media3Version = "1.11.1"
    implementation("androidx.media3:media3-exoplayer:$media3Version")
    implementation("androidx.media3:media3-exoplayer-hls:$media3Version")
    implementation("androidx.media3:media3-exoplayer-dash:$media3Version")
    implementation("androidx.media3:media3-ui:$media3Version")
    implementation("androidx.media3:media3-session:$media3Version")

    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.13.0")
    implementation("androidx.lifecycle:lifecycle-process:2.11.1")
    implementation("net.java.dev.jna:jna:5.19.1@aar")
    implementation("io.coil-kt:coil-compose:2.7.0")
    implementation("com.moizhassan.ffmpeg:ffmpeg-kit-16kb:6.1.1")

    // QR Scanner (CameraX + ZXing pure-Kotlin/Java, zero GMS dependency)
    val cameraxVersion = "1.4.2"
    implementation("androidx.camera:camera-core:$cameraxVersion")
    implementation("androidx.camera:camera-camera2:$cameraxVersion")
    implementation("androidx.camera:camera-lifecycle:$cameraxVersion")
    implementation("androidx.camera:camera-view:$cameraxVersion")
    implementation("com.google.zxing:core:3.5.3")

    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303")
}
