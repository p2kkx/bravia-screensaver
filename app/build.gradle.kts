plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "io.github.p2kkx.braviascreensaver"
    compileSdk = 35

    defaultConfig {
        applicationId = "io.github.p2kkx.braviascreensaver"
        minSdk = 26
        targetSdk = 35
        versionCode = 1
        versionName = "0.1.0"
    }

    // config/screensaver.yaml (gitignored, holds the credentials) is packaged as an asset,
    // so nothing has to be typed on the TV remote.
    sourceSets["main"].assets.srcDir("$rootDir/config")
    androidResources.ignoreAssetsPattern = "!*.example:!*.properties:!.*:!*~"

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }
}

dependencies {
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.8.1")
    implementation("androidx.exifinterface:exifinterface:1.3.7")
    implementation("org.snakeyaml:snakeyaml-engine:2.7")
    implementation("androidx.media3:media3-exoplayer:1.4.1")
    testImplementation("junit:junit:4.13.2")
}
