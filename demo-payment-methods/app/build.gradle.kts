import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

val localProperties = Properties().apply {
    val file = rootProject.file("local.properties")
    if (file.exists()) file.inputStream().use { load(it) }
}

// Both values are safe to ship in an app. The secret API key stays on the server.
fun hyperswitchValue(name: String): String =
    System.getenv(name)?.takeIf { it.isNotBlank() }
        ?: localProperties.getProperty(name)?.takeIf { it.isNotBlank() }
        ?: throw GradleException("$name is not set. Export it or add it to local.properties, see README.md.")

android {
    namespace = "io.hyperswitch.cardformdemo"
    compileSdk = 36

    defaultConfig {
        applicationId = "io.hyperswitch.cardformdemo"
        minSdk = 24
        targetSdk = 36
        versionCode = 1
        versionName = "1.0"

        buildConfigField("String", "PUBLISHABLE_KEY", "\"${hyperswitchValue("HYPERSWITCH_PUBLISHABLE_KEY")}\"")
        buildConfigField("String", "PROFILE_ID", "\"${hyperswitchValue("HYPERSWITCH_PROFILE_ID")}\"")
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"))
            signingConfig = signingConfigs.getByName("debug") // a demo: use your own key in a real app
        }
    }

    buildFeatures {
        buildConfig = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }
}

dependencies {
    // 2.1 Install the SDK
    implementation("io.hyperswitch:hyperswitch-sdk-android-payment-methods:1.0.0")

    // The app's own screens
    implementation("androidx.activity:activity-ktx:1.9.3")
    implementation("androidx.appcompat:appcompat:1.7.0")
    implementation("com.google.android.material:material:1.12.0")
}
