plugins {
    alias(libs.plugins.android.application)
}

android {
    namespace = "com.example.player"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.example.player"
        minSdk = 24
        targetSdk = 36
        versionCode = 1
        versionName = "1.0"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }
}

dependencies {
    implementation(libs.appcompat)
    implementation(libs.material)
    implementation(project(":media3-lib-exoplayer"))
    implementation(project(":media3-lib-exoplayer-dash"))
    implementation(project(":media3-lib-exoplayer-hls"))
    implementation(project(":media3-lib-ui"))

    testImplementation(libs.junit)
    androidTestImplementation(libs.ext.junit)
    androidTestImplementation(libs.espresso.core)
}
