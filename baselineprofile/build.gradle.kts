plugins { alias(libs.plugins.android.test); alias(libs.plugins.baselineprofile) }
android {
    namespace = "com.reiniertutoriales.vireoexplorertv.baselineprofile"
    compileSdk { version = release(37) { minorApiLevel = 2 } }
    // Generation needs API 28+ (rooted) or 33+; CI uses the API 36 Google TV image.
    defaultConfig { minSdk = 28; targetSdk = 37; testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner" }
    compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
    targetProjectPath = ":app"
}
baselineProfile { useConnectedDevices = true }
dependencies {
    implementation(libs.androidx.test.junit)
    implementation(libs.uiautomator)
    implementation(libs.benchmark.macro.junit4)
}
