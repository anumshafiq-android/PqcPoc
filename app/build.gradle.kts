plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
}

val okhttp4Version = "4.12.0"
val okhttp5Version = "5.1.0"
val retrofitVersion = "3.0.0"
val conscryptVersion = "2.10.0"
val playServicesBasementVersion = "18.12.0"
val cronetEmbeddedVersion = "500.1.0"
val playServicesCronetVersion = "18.1.1"

kotlin {
    compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_11) }
}

android {
    namespace = "com.example.pqcpoc"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.example.pqcpoc"
        minSdk = 29
        targetSdk = 35
        versionCode = 1
        versionName = "1.0"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        buildConfigField("String", "RETROFIT_VERSION", "\"$retrofitVersion\"") // PQC
        buildConfigField("String", "CONSCRYPT_VERSION", "\"$conscryptVersion\"") // PQC
    }

    // PQC: one APK per OkHttp major version (TC07), installable side by side
    flavorDimensions += "okhttp"
    productFlavors {
        create("okhttp4") {
            dimension = "okhttp"
            applicationIdSuffix = ".okhttp4"
            versionNameSuffix = "-okhttp4"
        }
        create("okhttp5") {
            dimension = "okhttp"
            applicationIdSuffix = ".okhttp5"
            versionNameSuffix = "-okhttp5"
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }
    buildFeatures {
        compose = true
        buildConfig = true // PQC
    }
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.ui)
    implementation(libs.androidx.ui.graphics)
    implementation(libs.androidx.ui.tooling.preview)
    implementation(libs.androidx.material3)

    // PQC
    "okhttp4Implementation"("com.squareup.okhttp3:okhttp:$okhttp4Version")
    "okhttp5Implementation"("com.squareup.okhttp3:okhttp:$okhttp5Version")
    implementation("com.squareup.retrofit2:retrofit:$retrofitVersion")
    implementation("org.conscrypt:conscrypt-android:$conscryptVersion") // PQC: bundled TLS with X25519MLKEM768
    implementation("com.google.android.gms:play-services-basement:$playServicesBasementVersion") // PQC: ProviderInstaller (Play services TLS)
    implementation("org.chromium.net:cronet-embedded:$cronetEmbeddedVersion") // PQC: Cronet bundled in the app (Chromium 155)
    implementation("com.google.android.gms:play-services-cronet:$playServicesCronetVersion") // PQC: Cronet from Google Play services
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.8.1")
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)

    testImplementation(libs.junit)
    "testOkhttp4Implementation"("com.squareup.okhttp3:mockwebserver:$okhttp4Version") // PQC
    "testOkhttp5Implementation"("com.squareup.okhttp3:mockwebserver:$okhttp5Version") // PQC
    "testOkhttp4Implementation"("com.squareup.okhttp3:okhttp-tls:$okhttp4Version") // PQC: HTTPS mock server
    "testOkhttp5Implementation"("com.squareup.okhttp3:okhttp-tls:$okhttp5Version") // PQC: HTTPS mock server

    androidTestImplementation(libs.androidx.junit)
    androidTestImplementation(libs.androidx.espresso.core)
    androidTestImplementation(platform(libs.androidx.compose.bom))
    androidTestImplementation(libs.androidx.ui.test.junit4)
    debugImplementation(libs.androidx.ui.tooling)
    debugImplementation(libs.androidx.ui.test.manifest)
}
