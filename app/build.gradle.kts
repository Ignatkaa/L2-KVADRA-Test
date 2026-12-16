plugins { id("com.android.application"); id("org.jetbrains.kotlin.android") }
android {
    namespace = "com.l2farm.kvadratest"
    compileSdk = 35
    defaultConfig { applicationId = "com.l2farm.kvadratest"; minSdk = 26; targetSdk = 34; versionCode = 34; versionName = "2.6.1-tablet" }
    buildTypes { getByName("debug") { applicationIdSuffix = if (providers.gradleProperty("hawkeyeSideTest").orNull == "true") ".tablet24" else ".tablet" } }
    compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
    kotlinOptions { jvmTarget = "17" }
}

dependencies {
    implementation("com.google.mlkit:text-recognition:16.0.1")
    testImplementation("junit:junit:4.13.2")
}
