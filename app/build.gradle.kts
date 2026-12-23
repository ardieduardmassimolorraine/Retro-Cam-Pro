plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.retrocam.app"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.retrocam.app"
        minSdk = 26
        targetSdk = 34
        versionCode = 18
        versionName = "12"
    }

    // Clave fija: así cada versión nueva se instala encima de la anterior como una actualización normal
    signingConfigs {
        create("retro") {
            storeFile = file("retrocam.keystore")
            storePassword = "retrocam12"
            keyAlias = "retrocam"
            keyPassword = "retrocam12"
        }
    }

    buildTypes {
        debug {
            signingConfig = signingConfigs.getByName("retro")
        }
        release {
            isMinifyEnabled = false
            signingConfig = signingConfigs.getByName("retro")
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
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.appcompat:appcompat:1.7.0")
    val camerax = "1.3.4"
    implementation("androidx.camera:camera-core:$camerax")
    implementation("androidx.camera:camera-camera2:$camerax")
    implementation("androidx.camera:camera-lifecycle:$camerax")
}
