plugins { alias(libs.plugins.android); alias(libs.plugins.compose); alias(libs.plugins.baselineprofile) }
android {
 namespace = "com.reiniertutoriales.vireoexplorertv"
 compileSdk { version = release(37) { minorApiLevel = 2 } }
 defaultConfig { applicationId = "com.reiniertutoriales.vireoexplorertv"; minSdk = 24; targetSdk = 37; versionCode = 13; versionName = "0.1.10" }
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
    implementation(libs.smbj.rpc)
    constraints {
        // smbj-rpc asks for the server flavour of Guava, which needs newer Java APIs than Android 7 has.
        implementation(libs.guava)
        // smbj-rpc asks for commons-io 2.7 and commons-lang3 3.4, which have published vulnerabilities.
        implementation(libs.commons.io)
        implementation(libs.commons.lang3)
        // smbj 0.15.0 asks for asn-one 0.6.0, which allocates any length a server declares in its login
        // reply: a few bytes exhaust memory. 0.8.0 rejects the reply with ASN1ParseException.
        implementation(libs.asn.one)
        // smbj 0.15.0 asks for 1.85.2 and 2.0.18; these are the current stable releases.
        implementation(libs.bouncycastle)
        implementation(libs.slf4j.api)
    }
    implementation(libs.media3.exoplayer)
    implementation(libs.media3.ui)
    implementation(libs.media3.session)
    implementation(libs.tv.material)
    implementation(libs.compose.foundation)
    implementation(libs.activity.compose)
    implementation(libs.coroutines)
    testImplementation(libs.junit)
    testImplementation(libs.asn.one)
}
