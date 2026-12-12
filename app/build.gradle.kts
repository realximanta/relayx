plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

val apiId = System.getenv("TELEGRAM_API_ID").orEmpty()
val apiHash = System.getenv("TELEGRAM_API_HASH").orEmpty()
require(apiId.isEmpty() || apiId.toIntOrNull()?.let { it > 0 } == true) { "Invalid TELEGRAM_API_ID" }
require(apiHash.isEmpty() || apiHash.matches(Regex("[0-9a-fA-F]{32}"))) { "Invalid TELEGRAM_API_HASH" }
val signingNames = listOf("RELAYX_KEYSTORE_PATH", "RELAYX_KEYSTORE_PASSWORD", "RELAYX_KEY_ALIAS", "RELAYX_KEY_PASSWORD")
val signingReady = signingNames.all { !System.getenv(it).isNullOrBlank() }

android {
    namespace = "com.relayx.app"
    compileSdk = 35
    defaultConfig {
        applicationId = "com.relayx.app"
        minSdk = 26
        targetSdk = 35
        versionCode = 1
        versionName = "0.1.0"
        buildConfigField("int", "TELEGRAM_API_ID", apiId.ifEmpty { "0" }.toInt().toString())
        buildConfigField("String", "TELEGRAM_API_HASH", "\"$apiHash\"")
    }
    signingConfigs {
        if (signingReady) {
            create("production") {
                storeFile = file(System.getenv("RELAYX_KEYSTORE_PATH"))
                storePassword = System.getenv("RELAYX_KEYSTORE_PASSWORD")
                keyAlias = System.getenv("RELAYX_KEY_ALIAS")
                keyPassword = System.getenv("RELAYX_KEY_PASSWORD")
            }
        }
    }
    buildTypes {
        release {
            isMinifyEnabled = false
            if (signingReady) signingConfig = signingConfigs.getByName("production")
        }
    }
    buildFeatures { compose = true; buildConfig = true }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
}

dependencies {
    implementation(platform("androidx.compose:compose-bom:2025.02.00"))
    implementation("androidx.activity:activity-compose:1.10.1")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.ui:ui-tooling-preview")
    debugImplementation("androidx.compose.ui:ui-tooling")
    testImplementation("junit:junit:4.13.2")
}
