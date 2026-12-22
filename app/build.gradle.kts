plugins { alias(libs.plugins.android); alias(libs.plugins.compose); alias(libs.plugins.baselineprofile) }
android {
 namespace = "com.reiniertutoriales.vireoexplorertv"
 compileSdk { version = release(37) { minorApiLevel = 2 } }
 defaultConfig { applicationId = "com.reiniertutoriales.vireoexplorertv"; minSdk = 24; targetSdk = 37; versionCode = 10; versionName = "0.1.7" }
 buildFeatures { compose = true; buildConfig = true }
 compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
 buildTypes { release { isMinifyEnabled = true; isShrinkResources = true; signingConfig = signingConfigs.getByName("debug"); proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro") } }
}
// Profiles come from :baselineprofile on a TV emulator (tests/run_baseline_profile.sh) and are committed
// under src/release/generated; DEX layout groups startup classes into the primary dex.
baselineProfile {
    automaticGenerationDuringBuild = false
    dexLayoutOptimization = true
}
dependencies {
    baselineProfile(project(":baselineprofile"))
    implementation(libs.core)
    implementation(libs.datastore.preferences)
    implementation(libs.exifinterface)
    implementation(libs.lifecycle.runtime.compose)
    implementation(libs.lifecycle.viewmodel.savedstate)
    implementation(libs.profileinstaller)
    implementation(libs.smbj)
    implementation(libs.media3.exoplayer)
    implementation(libs.media3.ui)
    implementation(libs.media3.session)
    implementation(libs.tv.material)
    implementation(libs.compose.foundation)
    implementation(libs.activity.compose)
    implementation(libs.coroutines)
    testImplementation(libs.junit)
}
