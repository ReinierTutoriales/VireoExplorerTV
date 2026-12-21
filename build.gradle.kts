// One classloader for AGP and the Baseline Profile plugin, which connects :app and :baselineprofile.
plugins {
    alias(libs.plugins.android) apply false
    alias(libs.plugins.android.test) apply false
    alias(libs.plugins.compose) apply false
    alias(libs.plugins.baselineprofile) apply false
}
