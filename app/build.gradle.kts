import java.util.Properties

plugins {
    // AGP 9 compiles Kotlin itself; no separate Kotlin plugin is needed.
    alias(libs.plugins.android.application)
}

// The key that signs releases is kept outside the project. Without it, releases are built unsigned.
val signingFile = rootProject.file("../signing/keystore.properties")
val signing = Properties().apply { if (signingFile.exists()) signingFile.inputStream().use(::load) }

android {
    namespace = "com.webstream.player"
    compileSdk = 37

    defaultConfig {
        applicationId = "io.github.bolto.sitereel"
        minSdk = 26
        targetSdk = 37
        versionCode = 3
        versionName = "0.1.2"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    signingConfigs {
        if (signingFile.exists()) create("release") {
            storeFile = signingFile.resolveSibling(signing.getProperty("storeFile"))
            storePassword = signing.getProperty("storePassword")
            keyAlias = signing.getProperty("keyAlias")
            keyPassword = signing.getProperty("keyPassword")
        }
    }

    buildTypes {
        release { signingConfig = signingConfigs.findByName("release") }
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
