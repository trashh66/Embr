import java.io.InputStream
import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.serialization)
}

android {
    namespace = "app.embr"
    compileSdk {
        version = release(37) { minorApiLevel = 2 }
    }

    defaultConfig {
        applicationId = "app.embr"
        minSdk = 28
        targetSdk = 34
        versionCode = 2
        versionName = "0.2.0"
        ndk { abiFilters += listOf("armeabi-v7a", "arm64-v8a") }
        val props = Properties()
        rootProject.file("local.properties").takeIf { it.exists() }?.inputStream()?.use<InputStream, Unit> { props.load(it) }
        val tmdbKey = (System.getenv("TMDB_KEY") ?: props.getProperty("tmdb.key") ?: "").trim()
            .replace("\\", "\\\\").replace("\"", "\\\"")
        buildConfigField("String", "TMDB_KEY", "\"$tmdbKey\"")
    }

    buildFeatures { buildConfig = true }

    buildTypes {
        getByName("release") {
            isMinifyEnabled = true
            isShrinkResources = true
            signingConfig = signingConfigs.getByName("debug")
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    lint {
        disable += setOf("ExpiredTargetSdkVersion", "OldTargetApi")
    }
}

dependencies {
    implementation(project(":core"))
    implementation(project(":vpn"))
    implementation(project(":launcher"))
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.zxing.core)
}
