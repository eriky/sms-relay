import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "dev.thedutch.smsrelay"
    compileSdk = 35

    defaultConfig {
        applicationId = "dev.thedutch.smsrelay"
        minSdk = 28
        targetSdk = 35
        versionCode = 15
        versionName = "0.15"
    }

    // The release key lives outside the repo. local.properties (not committed) names a file
    // with storeFile, storePassword, keyAlias and keyPassword, as `signing.file=/path/to/it`.
    // Without it, a release build comes out unsigned and cannot be installed.
    val signing = Properties().apply {
        val local = rootProject.file("local.properties")
        if (local.exists()) local.inputStream().use { load(it) }
    }.getProperty("signing.file")?.let { path ->
        Properties().apply { file(path).inputStream().use { load(it) } }
    }

    signingConfigs {
        if (signing != null) {
            create("release") {
                storeFile = file(signing.getProperty("storeFile"))
                storePassword = signing.getProperty("storePassword")
                keyAlias = signing.getProperty("keyAlias")
                keyPassword = signing.getProperty("keyPassword")
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            if (signing != null) signingConfig = signingConfigs.getByName("release")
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

dependencies {
    testImplementation("junit:junit:4.13.2")
}
