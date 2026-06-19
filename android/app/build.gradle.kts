import java.util.Properties
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

val localProperties = Properties().apply {
    val file = rootProject.file("local.properties")
    if (file.exists()) file.inputStream().use { load(it) }
}
fun localProperty(name: String): String? = localProperties[name] as? String
val appClientToken = providers.gradleProperty("APP_CLIENT_TOKEN").orNull
    ?: localProperty("APP_CLIENT_TOKEN")
    ?: providers.environmentVariable("APP_CLIENT_TOKEN").orNull
    ?: ""
val appUploadToken = providers.gradleProperty("APP_UPLOAD_TOKEN").orNull
    ?: localProperty("APP_UPLOAD_TOKEN")
    ?: providers.environmentVariable("APP_UPLOAD_TOKEN").orNull
    ?: ""
fun buildConfigString(value: String): String =
    "\"" + value.replace("\\", "\\\\").replace("\"", "\\\"") + "\""

android {
    namespace = "com.gujiu.pdf"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.gujiu.pdf"
        minSdk = 24
        targetSdk = 36
        versionCode = 5
        versionName = "1.3.1"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        buildConfigField("String", "DEFAULT_SERVER_URL", "\"https://pdf.gujiu502.top/\"")
        buildConfigField("String", "APP_CLIENT_TOKEN", buildConfigString(appClientToken))
        buildConfigField("String", "APP_UPLOAD_TOKEN", buildConfigString(appUploadToken))
    }

    buildTypes {
        debug {
            buildConfigField("String", "DEFAULT_SERVER_URL", "\"https://pdf.gujiu502.top/\"")
        }
        release {
            isMinifyEnabled = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        viewBinding = true
        buildConfig = true
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
    }
}

dependencies {
    implementation("androidx.core:core-ktx:1.18.0")
    implementation("androidx.appcompat:appcompat:1.7.1")
    implementation("androidx.fragment:fragment-ktx:1.8.9")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.10.0")
    implementation("androidx.recyclerview:recyclerview:1.4.0")
    implementation("com.google.android.material:material:1.14.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.11.0")
    implementation("com.squareup.retrofit2:retrofit:3.0.0")
    implementation("com.squareup.retrofit2:converter-gson:3.0.0")

    testImplementation("junit:junit:4.13.2")
}
