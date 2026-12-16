import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
}

android {
    namespace = "com.bkktv.app"
    compileSdk = 36
    defaultConfig {
        applicationId = "com.bkktv.app"
        minSdk = 23
        targetSdk = 35
        versionCode = 7
        versionName = "1.5.1"
    }
    // Release signing comes from keystore.properties (not in git; see README "ออกเวอร์ชันใหม่"). Updates install over an
    // older version only when both are signed with the same key, so the keystore must be kept and backed up.
    val ks = rootProject.file("keystore.properties").takeIf { it.exists() }?.let { f -> Properties().apply { f.inputStream().use(::load) } }
    if (ks != null) signingConfigs.create("release") {
        storeFile = file(ks.getProperty("storeFile"))
        storePassword = ks.getProperty("storePassword")
        keyAlias = ks.getProperty("keyAlias")
        keyPassword = ks.getProperty("keyPassword")
    }
    buildTypes {
        release { if (ks != null) signingConfig = signingConfigs.getByName("release") }
        // A separate app ("BKK TV debug"), so a test build installs beside the release one without a signature clash
        // and never touches its playlists and settings
        debug {
            applicationIdSuffix = ".debug"
            versionNameSuffix = "-debug"
        }
    }
    buildFeatures { compose = true }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
}

dependencies {
    implementation(libs.core.ktx)
    implementation(libs.activity.compose)
    implementation(libs.compose.ui)
    implementation(libs.compose.foundation)
    implementation(libs.compose.material3)
    implementation(libs.compose.material.icons.core)
    implementation(libs.media3.exoplayer)
    implementation(libs.media3.hls)
    implementation(libs.media3.dash)
    implementation(libs.media3.ui)
    implementation(libs.coil.compose)
    implementation(libs.okhttp)
    implementation(libs.okhttp.doh)
    implementation(libs.media3.okhttp)
    implementation(libs.zxing.core)
    testImplementation(libs.junit)
}
