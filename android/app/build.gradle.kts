plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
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
        release {
            signingConfig = signingConfigs.getByName("debug")
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"))
        }
        // La version publiée, plus les entrées des essais automatiques : c'est elle que l'émulateur essaie.
        create("essai") {
            initWith(getByName("release"))
            matchingFallbacks += "release"
            buildConfigField("boolean", "ESSAI", "true")
        }
        all { if (name != "essai") buildConfigField("boolean", "ESSAI", "false") }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    buildFeatures { buildConfig = true; compose = true }
    // ce qu'Echo-system partage avec Echo-maps, sous licence libre
    sourceSets["main"].run { java.srcDir("../../maps/commun/android/java"); res.srcDir("../../maps/commun/android/res") }
}

kotlin { compilerOptions { jvmTarget = org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17 } }

dependencies {
    implementation(platform("androidx.compose:compose-bom:2025.12.00"))
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.activity:activity-compose:1.11.0")
    implementation("androidx.core:core-ktx:1.16.0")
    implementation("androidx.profileinstaller:profileinstaller:1.4.1")
    implementation("androidx.webkit:webkit:1.18.0")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("com.journeyapps:zxing-android-embedded:4.3.0")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20250517") // celui d'Android n'est qu'une coquille dans ces essais
}
