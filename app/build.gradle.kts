import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

val nativePins = Properties().apply {
    rootProject.file("scripts/native.lock").inputStream().use { load(it) }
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
        buildConfigField("String", "TDLIB_REVISION", "\"${nativePins.getProperty("TD_REV")}\"")
        applicationId = "com.relayx.app"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        ndk { abiFilters += listOf("arm64-v8a", "x86_64") }
        minSdk = 26
        targetSdk = 35
        versionCode = 1
        versionName = "0.1.0"
        buildConfigField("int", "TELEGRAM_API_ID", apiId.ifEmpty { "0" }.toInt().toString())
        buildConfigField("String", "TELEGRAM_API_HASH", "\"$apiHash\"")
    }
    packaging.jniLibs.keepDebugSymbols += "**/libtdjni.so"
    sourceSets["main"].apply {
        java.srcDir(rootProject.file("native-dist/java"))
        jniLibs.srcDir(rootProject.file("native-dist/jniLibs"))
        assets.srcDir(rootProject.file("native-dist/assets"))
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
    implementation("androidx.annotation:annotation:1.9.1")
    implementation("androidx.navigation:navigation-compose:2.8.9")
    androidTestImplementation("androidx.test.ext:junit:1.2.1")
    androidTestImplementation("androidx.test:runner:1.6.2")
    androidTestImplementation(platform("androidx.compose:compose-bom:2025.02.00"))
    androidTestImplementation("androidx.compose.ui:ui-test-junit4")
    debugImplementation("androidx.compose.ui:ui-test-manifest")
    testImplementation("junit:junit:4.13.2")
}

val verifyNativeInputs by tasks.registering {
    doLast {
        val native = rootProject.file("native-dist")
        for (abi in listOf("arm64-v8a", "x86_64")) {
            check(native.resolve("jniLibs/$abi/libtdjni.so").isFile) {
                "Missing TDLib for $abi. Run scripts/build-tdlib.sh first (docs/SETUP.md)."
            }
        }
    }
}
tasks.named("preBuild") { dependsOn(verifyNativeInputs) }

tasks.register("writeAuditInventory") {
    val runtime = configurations.named("releaseRuntimeClasspath")
    val report = layout.buildDirectory.file("audit/runtime.tsv")
    outputs.file(report)
    inputs.files(runtime)
    doLast {
        val coordinates = runtime.get().incoming.resolutionResult.allComponents
            .mapNotNull { it.id as? org.gradle.api.artifacts.component.ModuleComponentIdentifier }
            .map { "${it.group}:${it.module}\t${it.version}" }.sorted()
        check(coordinates.isNotEmpty())
        report.get().asFile.apply {
            parentFile.mkdirs()
            writeText(coordinates.joinToString("\n", postfix = "\n"))
        }
    }
}
