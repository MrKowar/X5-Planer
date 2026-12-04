plugins {
    alias(libs.plugins.android.application)
    id("com.google.gms.google-services")
}
android {
    buildFeatures {
    buildConfig = true
}
    namespace = "com.example.x5planer"
    compileSdk {
        version = release(36) {
            minorApiLevel = 1
        }
    }

    defaultConfig {
        applicationId = "com.example.x5planer"
        minSdk = 26
        targetSdk = 36
        versionCode = 27
        versionName = "27.0"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    buildTypes {
        // Курьерам раздаётся debug-сборка — поэтому сжатие и запутывание кода R8 включены и в ней
        debug {
            isMinifyEnabled = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
        release {
            optimization {
                enable = false
            }
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }
}

dependencies {
    implementation(libs.activity.ktx)
    implementation(libs.appcompat)
    implementation(libs.constraintlayout)
    implementation(libs.material)
    testImplementation(libs.junit)
    androidTestImplementation(libs.espresso.core)
    androidTestImplementation(libs.ext.junit)
    implementation("androidx.work:work-runtime:2.9.1")
    implementation("com.google.firebase:firebase-database:20.3.0")
    // Вход в Firebase (анонимный пропуск телефона) — по нему правила базы решают, кому что можно
    implementation("com.google.firebase:firebase-auth:22.3.1")
    // Местоположение через сервисы Google — как в Google Картах
    implementation("com.google.android.gms:play-services-location:21.3.0")
}