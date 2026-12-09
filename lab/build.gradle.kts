plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

val shared = tasks.register<Sync>("copyRecognitionSources") {
    from("../app/src/main/java/com/gy/rotarapida") {
        include("AgencyMarkers.kt", "PaddedCage.kt", "ExperimentalGeometry.kt",
                "RouteParser.kt", "ModalFilter.kt")
    }
    into(layout.buildDirectory.dir("generated/reference"))
}
android {
    namespace = "com.gy.rotarapida.lab"
    compileSdk = 35
    defaultConfig {
        applicationId = "com.gy.rotarapida.s24pairlab"
        minSdk = 30
        targetSdk = 35
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        versionCode = 2
        versionName = "85.25-pair-lab.2"
    }
    buildTypes.getByName("release") { signingConfig = signingConfigs.getByName("debug") }
    sourceSets["main"].java.srcDir(layout.buildDirectory.dir("generated/reference"))
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
}
tasks.named("preBuild").configure { dependsOn(shared) }
dependencies {
    implementation("androidx.activity:activity:1.9.3")
    androidTestImplementation("androidx.test:runner:1.6.2")
    androidTestImplementation("androidx.test.ext:junit:1.2.1")
    androidTestImplementation("androidx.test.uiautomator:uiautomator:2.3.0")
    implementation("com.google.mlkit:text-recognition:16.0.1")
    testImplementation("junit:junit:4.13.2")
}
