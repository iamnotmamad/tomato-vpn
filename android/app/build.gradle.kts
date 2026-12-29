import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

val keystorePropertiesFile = rootProject.file("keystore.properties")
val keystoreProperties = Properties().apply {
    if (keystorePropertiesFile.exists()) {
        keystorePropertiesFile.inputStream().use { load(it) }
    }
}

fun signingValue(envName: String, legacyEnvName: String, propName: String): String? =
    System.getenv(envName)?.takeIf { it.isNotBlank() }
        ?: System.getenv(legacyEnvName)?.takeIf { it.isNotBlank() }
        ?: keystoreProperties.getProperty(propName)?.takeIf { it.isNotBlank() }

val releaseStorePath = signingValue("ZONEBLADE_KEYSTORE", "TOMATO_KEYSTORE", "storeFile")
val releaseStorePassword = signingValue("ZONEBLADE_STORE_PASSWORD", "TOMATO_STORE_PASSWORD", "storePassword")
val releaseKeyAlias = signingValue("ZONEBLADE_KEY_ALIAS", "TOMATO_KEY_ALIAS", "keyAlias") ?: "zoneblade"
val releaseKeyPassword = signingValue("ZONEBLADE_KEY_PASSWORD", "TOMATO_KEY_PASSWORD", "keyPassword") ?: releaseStorePassword
val releaseSigningReady = releaseStorePath != null &&
    file(releaseStorePath).exists() &&
    !releaseStorePassword.isNullOrEmpty() &&
    !releaseKeyPassword.isNullOrEmpty()

android {
    namespace = "io.zoneblade.android"
    compileSdk = 35

    defaultConfig {
        applicationId = "io.zoneblade.android"
        minSdk = 26
        targetSdk = 35
        versionCode = 208
        versionName = "0.2.8"
    }

    signingConfigs {
        if (releaseSigningReady) {
            create("release") {
                storeFile = file(releaseStorePath!!)
                storePassword = releaseStorePassword
                keyAlias = releaseKeyAlias
                keyPassword = releaseKeyPassword
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            signingConfig = signingConfigs.findByName("release")
        }
    }

    lint {
        checkReleaseBuilds = false
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }

    splits {
        abi {
            isEnable = true
            reset()
            include("arm64-v8a", "x86_64")
            isUniversalApk = false
        }
    }

    packaging {
        jniLibs {
            useLegacyPackaging = false
        }
    }
}

dependencies {
    implementation(kotlin("stdlib"))
}
