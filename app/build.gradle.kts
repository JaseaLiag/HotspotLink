plugins {
    id("com.android.application") version "8.10.1"
    id("org.jetbrains.kotlin.android") version "2.1.21"
}
android {
    namespace = "liang.hotspot.link"
    compileSdk = 34
    defaultConfig {
        applicationId = "liang.hotspot.link"
        minSdk = 34
        targetSdk = 34
        versionCode = 6
        versionName = "1.5"
    }
}
dependencies {
    implementation("com.github.topjohnwu.libsu:service:6.0.0")
    implementation("dev.rikka.shizuku:api:13.1.5")
    implementation("dev.rikka.shizuku:provider:13.1.5")
}
