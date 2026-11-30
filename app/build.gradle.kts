plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

val buildNumber = System.getenv("GITHUB_RUN_NUMBER")?.toIntOrNull() ?: 1

// Cross-device sync (Cloud Firestore). Set as GitHub repository variables for CI builds,
// or in ~/.gradle/gradle.properties / local gradle.properties for local builds. Blank = sync hidden.
fun syncSetting(name: String): String =
    (System.getenv(name) ?: (project.findProperty(name) as String?) ?: "").trim().replace("\"", "")

android {
    namespace = "com.reelhouse.tv"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.reelhouse.tv"
        minSdk = 23
        targetSdk = 34
        versionCode = buildNumber
        versionName = "1.0.$buildNumber"
        buildConfigField("String", "FIREBASE_PROJECT_ID", "\"${syncSetting("FIREBASE_PROJECT_ID")}\"")
        buildConfigField("String", "FIREBASE_API_KEY", "\"${syncSetting("FIREBASE_API_KEY")}\"")
        buildConfigField("String", "TMDB_API_KEY", "\"${syncSetting("TMDB_API_KEY")}\"")
    }

    signingConfigs {
        create("release") {
            storeFile = file("reelhouse.keystore")
            storePassword = "reelhouse"
            keyAlias = "reelhouse"
            keyPassword = "reelhouse"
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            signingConfig = signingConfigs.getByName("release")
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
    lint {
        checkReleaseBuilds = false
        abortOnError = false
    }
}

dependencies {
    val composeBom = platform("androidx.compose:compose-bom:2024.09.03")
    implementation(composeBom)
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")

    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.documentfile:documentfile:1.0.1")
    implementation("androidx.activity:activity-compose:1.9.2")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.6")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.6")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.8.1")

    implementation("io.coil-kt:coil-compose:2.7.0")

    implementation("androidx.media3:media3-exoplayer:1.4.1")
    implementation("androidx.media3:media3-exoplayer-hls:1.4.1")
    implementation("androidx.media3:media3-ui:1.4.1")
}
