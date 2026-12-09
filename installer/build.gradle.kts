plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

val vCode = (project.findProperty("appVersionCode") as String?)?.toIntOrNull() ?: 1
val vName = (project.findProperty("appVersionName") as String?) ?: "1.0.0"

// Same Supabase project as Shadow Parent (the URL and publishable key are public; row level security protects the data).
val sbUrl = System.getenv("SUPABASE_URL") ?: (project.findProperty("supabaseUrl") as String?) ?: ""
val sbKey = System.getenv("SUPABASE_KEY") ?: (project.findProperty("supabaseKey") as String?) ?: ""

android {
    namespace = "com.shadowparent.installer"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.shadowparent.installer"
        minSdk = 26
        targetSdk = 34
        versionCode = vCode
        versionName = vName
        buildConfigField("String", "SUPABASE_URL", "\"$sbUrl\"")
        buildConfigField("String", "SUPABASE_KEY", "\"$sbKey\"")
    }

    // Same shared key as Shadow Parent / Shadow Kid.
    signingConfigs {
        create("shared") {
            storeFile = file(System.getenv("KEYSTORE_FILE") ?: "../keystore/shadowparent.jks")
            storePassword = System.getenv("KEYSTORE_PASSWORD") ?: "shadowparent"
            keyAlias = System.getenv("KEY_ALIAS") ?: "shadowparent"
            keyPassword = System.getenv("KEY_PASSWORD") ?: "shadowparent"
        }
    }
    buildTypes {
        release {
            signingConfig = signingConfigs.getByName("shared")
            isMinifyEnabled = false
        }
        debug {
            signingConfig = signingConfigs.getByName("shared")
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
        abortOnError = false
        checkReleaseBuilds = false
    }
}

dependencies {
    implementation(project(":core"))
    implementation(platform("androidx.compose:compose-bom:2024.09.03"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.activity:activity-compose:1.9.2")
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.work:work-runtime-ktx:2.9.1")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.8.1")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
}
