import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
}

// -PokhttpVersion=5.1.0 runs the sample and its phone tests on OkHttp 5.
val okhttpVersion = providers.gradleProperty("okhttpVersion").getOrElse("4.12.0")

kotlin { compilerOptions { jvmTarget.set(JvmTarget.JVM_11) } }

android {
    namespace = "io.github.anumshafiqandroid.pqc.sample"
    compileSdk = 35
    defaultConfig {
        applicationId = "io.github.anumshafiqandroid.pqc.sample"
        minSdk = 21
        targetSdk = 35
        versionCode = 1
        versionName = "1.0"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }
    buildTypes {
        release { // minified, to prove the library survives R8; debug-signed so it can be installed
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"))
            signingConfig = signingConfigs.getByName("debug")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }
    buildFeatures { compose = true }
    packaging { resources.excludes += "META-INF/versions/9/OSGI-INF/MANIFEST.MF" }
}

dependencies {
    implementation(project(":pqc"))
    implementation("com.squareup.okhttp3:okhttp:$okhttpVersion")
    implementation(libs.androidx.activity.compose)
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.ui)
    implementation(libs.androidx.material3)
    implementation(libs.androidx.lifecycle.runtime.compose)

    androidTestImplementation(libs.androidx.junit)
    androidTestImplementation("androidx.test:runner:1.7.0")
    androidTestImplementation("com.squareup.okhttp3:mockwebserver:$okhttpVersion")
    androidTestImplementation("com.squareup.okhttp3:okhttp-tls:$okhttpVersion")
}
