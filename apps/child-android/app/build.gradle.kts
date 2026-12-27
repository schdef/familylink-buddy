import java.io.File
import java.io.FileInputStream
import java.util.Properties
import org.gradle.api.GradleException

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

data class ReleaseSigningConfigData(
    val storeFile: File,
    val storePassword: String,
    val keyAlias: String,
    val keyPassword: String
)

fun resolveReleaseSigningConfig(): ReleaseSigningConfigData? {
    val envStoreFile = System.getenv("RELEASE_STORE_FILE")?.trim().orEmpty()
    val envStorePassword = System.getenv("RELEASE_STORE_PASSWORD")?.trim().orEmpty()
    val envKeyAlias = System.getenv("RELEASE_KEY_ALIAS")?.trim().orEmpty()
    val envKeyPassword = System.getenv("RELEASE_KEY_PASSWORD")?.trim().orEmpty()

    if (envStoreFile.isNotEmpty() &&
        envStorePassword.isNotEmpty() &&
        envKeyAlias.isNotEmpty() &&
        envKeyPassword.isNotEmpty()
    ) {
        val candidate = File(envStoreFile)
        if (candidate.exists()) {
            return ReleaseSigningConfigData(candidate, envStorePassword, envKeyAlias, envKeyPassword)
        }
    }

    val propCandidates = listOf(
        File(rootProject.projectDir, "../../keystore/key.properties"),
        File(rootProject.projectDir, "key.properties")
    )
    for (propsFile in propCandidates) {
        if (!propsFile.exists()) continue
        val props = Properties()
        FileInputStream(propsFile).use { props.load(it) }
        val rawPath = props.getProperty("storeFile")?.trim().orEmpty()
        val storePassword = props.getProperty("storePassword")?.trim().orEmpty()
        val keyAlias = props.getProperty("keyAlias")?.trim().orEmpty()
        val keyPassword = props.getProperty("keyPassword")?.trim().orEmpty()

        if (rawPath.isNotEmpty() &&
            storePassword.isNotEmpty() &&
            keyAlias.isNotEmpty() &&
            keyPassword.isNotEmpty()
        ) {
            val resolvedStore = if (File(rawPath).isAbsolute) {
                File(rawPath)
            } else {
                File(propsFile.parentFile, rawPath)
            }
            if (resolvedStore.exists()) {
                return ReleaseSigningConfigData(resolvedStore, storePassword, keyAlias, keyPassword)
            }
        }
    }
    return null
}

val releaseSigningData = resolveReleaseSigningConfig()

android {
    namespace = "com.familylink.buddy.child"
    compileSdk = 34

    if (releaseSigningData != null) {
        signingConfigs {
            create("release") {
                storeFile = releaseSigningData.storeFile
                storePassword = releaseSigningData.storePassword
                keyAlias = releaseSigningData.keyAlias
                keyPassword = releaseSigningData.keyPassword
            }
        }
    } else if (System.getenv("REQUIRE_RELEASE_SIGNING") == "true") {
        throw GradleException(
            "Release signing is required (REQUIRE_RELEASE_SIGNING=true), but no release keystore was configured. " +
                "Provide RELEASE_STORE_FILE/RELEASE_STORE_PASSWORD/RELEASE_KEY_ALIAS/RELEASE_KEY_PASSWORD or keystore/key.properties."
        )
    }

    defaultConfig {
        applicationId = "com.familylink.buddy.child"
        minSdk = 29
        targetSdk = 34
        versionCode = 24
        versionName = "1.2.12"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        vectorDrawables {
            useSupportLibrary = true
        }
        val useEmulatorProp = project.findProperty("useEmulator")?.toString() ?: "false"
        buildConfigField("boolean", "USE_EMULATOR", useEmulatorProp)
        ndk {
            abiFilters.addAll(setOf("arm64-v8a", "x86_64"))
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            if (releaseSigningData != null) {
                signingConfig = signingConfigs.getByName("release")
            } else {
                logger.warn("WARNING: Release keystore not found; falling back to debug signing config for child release build.")
                signingConfig = signingConfigs.getByName("debug")
            }
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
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
    composeOptions {
        kotlinCompilerExtensionVersion = "1.5.14"
    }
    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
    }
    lint {
        abortOnError = false
        checkReleaseBuilds = false
    }
}

dependencies {
    implementation("androidx.core:core-ktx:1.12.0")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.7.0")
    implementation("androidx.activity:activity-compose:1.8.2")

    // Jetpack Compose
    implementation(platform("androidx.compose:compose-bom:2024.02.00"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.material3:material3")

    // Jetpack Glance (Widgets)
    implementation("androidx.glance:glance-appwidget:1.1.0")

    // WorkManager (Background processing)
    implementation("androidx.work:work-runtime-ktx:2.9.0")

    // DataStore (Preferences and caching)
    implementation("androidx.datastore:datastore-preferences:1.1.1")

    // QR Code Generation
    implementation("com.google.zxing:core:3.5.3")

    // WebRTC for Walkie-Talkie Comms
    implementation("io.github.webrtc-sdk:android:114.5735.10")

    // Testing
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303")
    androidTestImplementation("androidx.test.ext:junit:1.1.5")
    androidTestImplementation("androidx.test.espresso:espresso-core:3.5.1")
    androidTestImplementation(platform("androidx.compose:compose-bom:2024.02.00"))
    androidTestImplementation("androidx.compose.ui:ui-test-junit4")
    debugImplementation("androidx.compose.ui:ui-tooling")
    debugImplementation("androidx.compose.ui:ui-test-manifest")
}
