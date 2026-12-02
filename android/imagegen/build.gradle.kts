import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.gujiu.imagegen"
    compileSdk = 36

    signingConfigs {
        create("release") {
            val defaultDebugStore: String = "${System.getProperty("user.home")}/.android/debug.keystore"
            storeFile = file(providers.environmentVariable("IMAGEGEN_KEYSTORE_FILE").orElse(defaultDebugStore).get())
            storePassword = providers.environmentVariable("IMAGEGEN_KEYSTORE_PASSWORD").orElse("android").get()
            keyAlias = providers.environmentVariable("IMAGEGEN_KEY_ALIAS").orElse("androiddebugkey").get()
            keyPassword = providers.environmentVariable("IMAGEGEN_KEY_PASSWORD").orElse("android").get()
        }
    }

    defaultConfig {
        applicationId = "com.gujiu.imagegen"
        minSdk = 24
        targetSdk = 36
        versionCode = providers.environmentVariable("IMAGEGEN_VERSION_CODE").map(String::toInt).orElse(10002).get()
        versionName = providers.environmentVariable("IMAGEGEN_VERSION_NAME").orElse("1.0.2").get()

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        buildConfigField("String", "GITHUB_REPO_OWNER", "\"gujiu502\"")
        buildConfigField("String", "GITHUB_REPO_NAME", "\"comfy-floating-assistant\"")
    }

    buildTypes {
        debug {
            applicationIdSuffix = ".studio"
        }
        release {
            isMinifyEnabled = true
            signingConfig = signingConfigs.getByName("release")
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
    implementation("androidx.activity:activity-ktx:1.12.1")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.10.0")
    implementation("androidx.recyclerview:recyclerview:1.4.0")
    implementation("com.google.android.material:material:1.14.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.11.0")
    implementation("com.squareup.retrofit2:retrofit:3.0.0")
    implementation("com.squareup.retrofit2:converter-gson:3.0.0")
    implementation("com.squareup.okhttp3:logging-interceptor:5.3.2")

    testImplementation("junit:junit:4.13.2")
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.11.0")
    testImplementation("com.squareup.okhttp3:mockwebserver3:5.3.2")
}
