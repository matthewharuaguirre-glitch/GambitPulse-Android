plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
}
android {
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    namespace = "com.gambitpulse.app"
    compileSdk = 35
    defaultConfig {
        applicationId = "com.gambitpulse.app"
        minSdk = 26
        targetSdk = 35
        versionCode = 1
        versionName = "2.4.0"
    }
    buildFeatures { compose = true }
    buildTypes {
        getByName("release") {
            isMinifyEnabled = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
    }
}
dependencies {
    implementation(project(":core-personality"))
    implementation(project(":core-engine"))
    implementation(project(":core-ui"))
    implementation(libs.androidx.activity.compose)
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.lifecycle.runtime)
    implementation(libs.kotlinx.coroutines.android)
    // Replays accessible SAN move history into a complete, rules-validated FEN.
    implementation("io.github.cvb941:kchesslib:1.0.2")
}
