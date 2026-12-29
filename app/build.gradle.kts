plugins {
    // AGP 9 compiles Kotlin itself; no separate Kotlin plugin is needed.
    alias(libs.plugins.android.application)
}

android {
    namespace = "com.webstream.player"
    compileSdk = 37

    defaultConfig {
        applicationId = "com.webstream.player"
        minSdk = 26
        targetSdk = 37
        versionCode = 1
        versionName = "0.1.0"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    androidResources {
        // Lists the app's languages in Android's per-app language settings.
        generateLocaleConfig = true
    }

    // The site list and page script are shared with other platforms, so they live in :shared.
    sourceSets["main"].assets.directories.add("../shared/assets")

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

dependencies {
    implementation(project(":shared"))
    implementation(libs.androidx.appcompat)
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.recyclerview)
    implementation(libs.androidx.webkit)
    implementation(libs.coil)
    implementation(libs.coil.network)
    implementation(libs.material)
    implementation(libs.media3.exoplayer)
    implementation(libs.media3.exoplayer.dash)
    implementation(libs.media3.exoplayer.hls)
    implementation(libs.media3.ui)
    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(libs.androidx.uiautomator)
}
