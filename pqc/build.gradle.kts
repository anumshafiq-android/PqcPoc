import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import org.jetbrains.kotlin.gradle.dsl.KotlinVersion

plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.kotlin.android)
    `maven-publish`
}

// OkHttp version the unit tests run on. The published library always declares 4.12.0.
val testOkHttpVersion = providers.gradleProperty("okhttpVersion").getOrElse("4.12.0")

kotlin {
    explicitApi()
    // Kotlin 1.9 metadata and stdlib, so apps on older Kotlin versions can use the library.
    coreLibrariesVersion = "1.9.25"
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_11)
        languageVersion.set(KotlinVersion.KOTLIN_1_9)
        apiVersion.set(KotlinVersion.KOTLIN_1_9)
    }
}

android {
    namespace = "io.github.anumshafiqandroid.pqc"
    compileSdk = 35
    defaultConfig { minSdk = 21 }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }
    testOptions { unitTests.isReturnDefaultValues = true } // android.util.Log
    publishing { singleVariant("release") { withSourcesJar() } }
}

dependencies {
    api("com.squareup.okhttp3:okhttp:4.12.0")
    api("org.jetbrains.kotlinx:kotlinx-coroutines-core:1.8.1")
    implementation("org.conscrypt:conscrypt-android:2.10.0")
    implementation("androidx.startup:startup-runtime:1.1.1")

    testImplementation(libs.junit)
    testImplementation("com.squareup.okhttp3:okhttp:$testOkHttpVersion")
    testImplementation("com.squareup.okhttp3:mockwebserver:$testOkHttpVersion")
    testImplementation("com.squareup.okhttp3:okhttp-tls:$testOkHttpVersion")
}

publishing {
    publications {
        register<MavenPublication>("release") {
            groupId = providers.gradleProperty("pqcGroup").getOrElse("com.github.anumshafiq-android.PqcPoc")
            artifactId = "pqc"
            version = providers.gradleProperty("pqcVersion").getOrElse("1.0.0-SNAPSHOT")
            afterEvaluate { from(components["release"]) }
        }
    }
}
