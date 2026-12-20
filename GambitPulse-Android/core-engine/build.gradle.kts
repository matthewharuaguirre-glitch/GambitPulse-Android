plugins { alias(libs.plugins.android.library); alias(libs.plugins.kotlin.android) }
android { namespace = "com.gambitpulse.core.engine"; compileSdk = 35; defaultConfig { minSdk = 26 } }
dependencies { implementation(project(":core-personality")); implementation(libs.kotlinx.coroutines.android); testImplementation(libs.junit) }
