plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

val numero = rootProject.file("../VERSION").readText().trim()

android {
    namespace = "fr.echosystem"
    compileSdk = 36
    defaultConfig {
        applicationId = "fr.echosystem"
        minSdk = 26
        targetSdk = 36
        versionName = numero
        versionCode = numero.split(".").fold(0) { n, x -> n * 1000 + x.toInt() }
    }
    buildTypes {
        // Signée ensuite avec la vraie clé, qui ne passe jamais par GitHub (voir publier.yml).
        release { signingConfig = signingConfigs.getByName("debug") }
    }
    // L'interface est exactement celle du PC : mêmes fichiers.
    sourceSets["main"].assets.srcDir("../../pc/ui")
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    buildFeatures { buildConfig = true }
}

dependencies {
    implementation("androidx.activity:activity-ktx:1.10.1")
    implementation("androidx.core:core-ktx:1.16.0")
    implementation("androidx.webkit:webkit:1.14.0")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("com.journeyapps:zxing-android-embedded:4.3.0")
    testImplementation("junit:junit:4.13.2")
}
