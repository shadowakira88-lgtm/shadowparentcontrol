plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
    id("com.google.gms.google-services")
}

val vCode = (project.findProperty("appVersionCode") as String?)?.toIntOrNull() ?: 1
val vName = (project.findProperty("appVersionName") as String?) ?: "1.0.0"

android {
    namespace = "com.shadowparent.parent"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.shadowparent.parent"
        minSdk = 26
        targetSdk = 34
        versionCode = vCode
        versionName = vName
        buildConfigField("String", "GITHUB_REPO", "\"shadowakira88-lgtm/shadowparentcontrol\"")
        buildConfigField("String", "UPDATE_ASSET", "\"parent.apk\"")
    }

    // One shared signing key for both apps (and future linked apps) so in-app updates work.
    // CI can override with env vars (see docs/SETUP.md); defaults use keystore/shadowparent.jks.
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
}
