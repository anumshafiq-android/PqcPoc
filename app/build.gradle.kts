plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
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
        buildConfigField("String", "RETROFIT_VERSION", "\"3.0.0\"") // PQC
    }

    // PQC: one APK per OkHttp major version (TC07), installable side by side
    flavorDimensions += "okhttp"
    productFlavors {
        create("okhttp4") {
            dimension = "okhttp"
            applicationIdSuffix = ".okhttp4"
            versionNameSuffix = "-okhttp4"
            buildConfigField("String", "OKHTTP_VERSION", "\"4.12.0\"")
        }
        create("okhttp5") {
            dimension = "okhttp"
            applicationIdSuffix = ".okhttp5"
            versionNameSuffix = "-okhttp5"
            buildConfigField("String", "OKHTTP_VERSION", "\"5.1.0\"")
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
    kotlinOptions { jvmTarget = "11" }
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
    "okhttp4Implementation"("com.squareup.okhttp3:okhttp:4.12.0")
    "okhttp5Implementation"("com.squareup.okhttp3:okhttp:5.1.0")
    implementation("com.squareup.retrofit2:retrofit:3.0.0")
    implementation("com.squareup.retrofit2:converter-scalars:3.0.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.8.1")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.7")

    testImplementation(libs.junit)
    "testOkhttp4Implementation"("com.squareup.okhttp3:mockwebserver:4.12.0") // PQC

    androidTestImplementation(libs.androidx.junit)
    androidTestImplementation(libs.androidx.espresso.core)
    androidTestImplementation(platform(libs.androidx.compose.bom))
    androidTestImplementation(libs.androidx.ui.test.junit4)
    debugImplementation(libs.androidx.ui.tooling)
    debugImplementation(libs.androidx.ui.test.manifest)
}
