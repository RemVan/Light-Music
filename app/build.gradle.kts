plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

val jamendoClientId = providers.gradleProperty("JAMENDO_CLIENT_ID")
    .orElse(providers.environmentVariable("JAMENDO_CLIENT_ID"))
    .getOrElse("")

android {
    namespace = "com.lightmusic"
    compileSdk = 35

    signingConfigs {
        create("release") {
            storeFile = file(
                System.getenv("RELEASE_KEYSTORE_PATH")
                    ?: error("Missing keystore path")
            )
            storePassword = System.getenv("RELEASE_STORE_PASSWORD")
                ?: error("Missing store password")
            keyAlias = System.getenv("RELEASE_KEY_ALIAS")
                ?: error("Missing key alias")
            keyPassword = System.getenv("RELEASE_KEY_PASSWORD")
                ?: error("Missing key password")
        }
    }

    defaultConfig {
        applicationId = "com.lightmusic"
        minSdk = 26
        targetSdk = 35
        versionCode = 13
        versionName = "5.5.0"

        buildConfigField(
            "String",
            "JAMENDO_CLIENT_ID",
            "\"$jamendoClientId\""
        )
    }

    buildFeatures {
        buildConfig = true
    }

    buildTypes {
        getByName("release") {
            signingConfig = signingConfigs.getByName("release")
            isMinifyEnabled = true
            isShrinkResources = true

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
}

dependencies {
    val composeBom = platform("androidx.compose:compose-bom:2024.12.01")

    implementation(composeBom)
    implementation("androidx.activity:activity-compose:1.10.0")
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.7")
    implementation("androidx.media3:media3-exoplayer:1.6.1")
    implementation("androidx.media3:media3-session:1.6.1")

    debugImplementation("androidx.compose.ui:ui-tooling")
}
