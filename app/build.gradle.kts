plugins {
    alias(libs.plugins.android.application)
}

/** Release signing key, from the environment; release builds are unsigned without it. */
val signingKeystore: String? = System.getenv("SIGNING_KEYSTORE")

android {
    namespace = "se.sonosdisplay"
    compileSdk = 30

    defaultConfig {
        applicationId = "se.sonosdisplay"
        minSdk = 23
        targetSdk = 30
        versionCode = System.getenv("VERSION_CODE")?.toIntOrNull() ?: 1
        versionName = System.getenv("VERSION_NAME") ?: "dev"
    }

    signingConfigs {
        if (signingKeystore != null) {
            create("release") {
                storeFile = file(signingKeystore)
                storePassword = System.getenv("SIGNING_STORE_PASSWORD")
                keyAlias = System.getenv("SIGNING_KEY_ALIAS")
                keyPassword = System.getenv("SIGNING_KEY_PASSWORD")
            }
        }
    }

    buildTypes {
        release {
            signingConfig = signingConfigs.findByName("release")
            isMinifyEnabled = false
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
    }
    lint {
        // The app is not published on Google Play.
        disable += "ExpiredTargetSdkVersion"
    }
    testOptions {
        // Android calls such as logging do nothing in unit tests.
        unitTests.isReturnDefaultValues = true
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.appcompat)
    implementation(libs.androidx.recyclerview)
    implementation(libs.nanohttpd)
    testImplementation(libs.junit)
    // The XML parser Android has built in, for the parsing tests off the device.
    testImplementation(libs.kxml2)
    // The JSON parser Android has built in, for the update tests off the device.
    testImplementation(libs.orgjson)
}
