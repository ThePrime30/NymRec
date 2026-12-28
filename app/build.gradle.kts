import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

// Release signing comes from keystore.properties (repo root, or keystore/keystore.properties) or from the
// environment variables SIGNING_STORE_FILE, SIGNING_STORE_PASSWORD, SIGNING_KEY_ALIAS, SIGNING_KEY_PASSWORD.
// None of these are in the public repository: without them `assembleRelease` produces an unsigned APK and
// `assembleDebug` a debug-signed one.
val releaseSigning: Map<String, String>? = run {
    val props = Properties()
    listOf("keystore.properties", "keystore/keystore.properties").map { rootProject.file(it) }
        .firstOrNull { it.isFile }?.inputStream()?.use { props.load(it) }
    fun value(key: String, env: String): String? = (props.getProperty(key) ?: System.getenv(env))?.takeIf { it.isNotBlank() }
    val m = mapOf(
        "storeFile" to value("storeFile", "SIGNING_STORE_FILE"),
        "storePassword" to value("storePassword", "SIGNING_STORE_PASSWORD"),
        "keyAlias" to value("keyAlias", "SIGNING_KEY_ALIAS"),
        "keyPassword" to value("keyPassword", "SIGNING_KEY_PASSWORD"),
    )
    if (m.values.all { it != null } && rootProject.file(m["storeFile"]!!).isFile) m.mapValues { it.value!! } else null
}

android {
    namespace = "com.nymrec.recorder"
    compileSdk = 35
    defaultConfig {
        applicationId = "com.nymrec.recorder"
        minSdk = 26
        targetSdk = 35
        versionCode = 4
        versionName = "1.2.1"
        vectorDrawables { useSupportLibrary = true }
        resourceConfigurations += listOf("en")
    }
    signingConfigs {
        if (releaseSigning != null) {
            create("release") {
                storeFile = rootProject.file(releaseSigning.getValue("storeFile"))
                storePassword = releaseSigning.getValue("storePassword")
                keyAlias = releaseSigning.getValue("keyAlias")
                keyPassword = releaseSigning.getValue("keyPassword")
            }
        }
    }
    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            if (releaseSigning != null) signingConfig = signingConfigs.getByName("release")
        }
        // Same package id for debug so the privileged server / Shizuku service paths stay identical.
        debug { versionNameSuffix = "-debug" }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    buildFeatures { compose = true; buildConfig = true; aidl = true }
    lint {
        abortOnError = true
        checkReleaseBuilds = true
        error += setOf("NewApi", "InlinedApi")
        disable += setOf("GradleDependency", "NewerVersionAvailable", "AndroidGradlePluginVersion")
    }
    packaging {
        resources { excludes += "/META-INF/{AL2.0,LGPL2.1}" }
        // app_process loads classes straight from the APK: keep dex uncompressed-friendly defaults.
    }
}

dependencies {
    val bom = platform("androidx.compose:compose-bom:2024.12.01")
    implementation(bom)
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.animation:animation")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.7")
    implementation("dev.chrisbanes.haze:haze:1.1.1")
    implementation("dev.rikka.shizuku:api:13.1.5")
    implementation("dev.rikka.shizuku:provider:13.1.5")
    implementation("org.lsposed.hiddenapibypass:hiddenapibypass:6.1")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303")
}
