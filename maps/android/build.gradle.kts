plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

val numero = rootProject.file("../VERSION").readText().trim()

android {
    namespace = "fr.echosystem.maps"
    compileSdk = 36
    defaultConfig {
        applicationId = "fr.echosystem.maps"
        minSdk = 26
        targetSdk = 36
        ndk { abiFilters += listOf("arm64-v8a", "armeabi-v7a") } // le moteur de la carte (MapLibre)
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
            ndk { abiFilters += "x86_64" }
        }
        all { if (name != "essai") buildConfigField("boolean", "ESSAI", "false") }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    buildFeatures { buildConfig = true; compose = true }
    sourceSets["main"].run { java.srcDir("../commun/android/java"); res.srcDir("../commun/android/res") } // ce qu'Echo-maps partage avec Echo-system
    packaging { jniLibs { useLegacyPackaging = true } } // compressé : un APK deux fois plus petit à télécharger
}

kotlin { compilerOptions { jvmTarget = org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17 } }

dependencies {
    implementation(platform("androidx.compose:compose-bom:2025.12.00"))
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.activity:activity-compose:1.11.0")
    implementation("androidx.core:core-ktx:1.16.0")
    implementation("androidx.profileinstaller:profileinstaller:1.4.1")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("org.maplibre.gl:android-sdk-opengl:13.9.0")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20250517") // celui d'Android n'est qu'une coquille dans ces essais
}
