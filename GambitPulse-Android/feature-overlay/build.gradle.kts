plugins { alias(libs.plugins.android.library); alias(libs.plugins.kotlin.android) }
android { namespace = "com.gambitpulse.feature.overlay"; compileSdk = 35; defaultConfig { minSdk = 26 } }
dependencies { implementation(project(":core-personality")) }
