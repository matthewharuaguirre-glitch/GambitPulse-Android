plugins { alias(libs.plugins.android.library); alias(libs.plugins.kotlin.android) }
android {
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    } namespace = "com.gambitpulse.core.engine"; compileSdk = 35; defaultConfig { minSdk = 26 } }
dependencies { implementation(project(":core-personality")); implementation(libs.kotlinx.coroutines.android); testImplementation(libs.junit) }
