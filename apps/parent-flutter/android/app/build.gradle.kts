import java.io.File
import java.io.FileInputStream
import java.util.Properties
import org.gradle.api.GradleException

plugins {
    id("com.android.application")
    id("kotlin-android")
    // The Flutter Gradle Plugin must be applied after the Android and Kotlin Gradle plugins.
    id("dev.flutter.flutter-gradle-plugin")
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
        File(rootProject.projectDir, "../../../keystore/key.properties"),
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
    namespace = "com.familylink.buddy.parent"
    compileSdk = flutter.compileSdkVersion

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

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = JavaVersion.VERSION_17.toString()
    }

    defaultConfig {
        // TODO: Specify your own unique Application ID (https://developer.android.com/studio/build/application-id.html).
        applicationId = "com.familylink.buddy.parent"
        // You can update the following values to match your application needs.
        // For more information, see: https://flutter.dev/to/review-gradle-config.
        minSdk = flutter.minSdkVersion
        targetSdk = flutter.targetSdkVersion
        versionCode = flutter.versionCode
        versionName = flutter.versionName
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            isShrinkResources = false
            if (releaseSigningData != null) {
                signingConfig = signingConfigs.getByName("release")
            } else {
                logger.warn("WARNING: Release keystore not found; falling back to debug signing config for parent release build.")
                signingConfig = signingConfigs.getByName("debug")
            }
        }
    }
}

flutter {
    source = "../.."
}
