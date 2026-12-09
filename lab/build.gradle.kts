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
        versionCode = 1
        versionName = "85.25-pair-lab"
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
    implementation("com.google.mlkit:text-recognition:16.0.1")
    testImplementation("junit:junit:4.13.2")
}
