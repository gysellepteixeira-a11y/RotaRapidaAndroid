plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.gy.rotarapida"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.gy.rotarapida"
        minSdk = 30
        targetSdk = 35
        versionCode = 8525
        versionName = "85.25-test"
    }

    buildTypes {
        getByName("debug") {
            applicationIdSuffix = ".pocotextv851"
        }
        release {
            applicationIdSuffix = ".v8525test"
            isDebuggable = false
            signingConfig = signingConfigs.getByName("debug")
            isMinifyEnabled = false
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
    testImplementation("junit:junit:4.13.2")
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.appcompat:appcompat:1.7.0")
    implementation("com.google.android.material:material:1.12.0")
    implementation("com.google.mlkit:text-recognition:16.0.1")
}
