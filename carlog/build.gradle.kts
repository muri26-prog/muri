plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

// Stable signing: CI builds with signing/muri-apps.p12 when the SIGNING_PASSWORD secret is set, so a new
// APK installs over the old one and keeps the app's data. Without it (local builds, forks) Android's
// per-machine debug key is used.
val signingPassword: String? = System.getenv("SIGNING_PASSWORD")?.takeIf { it.isNotBlank() }

android {
    namespace = "com.muri.carlog"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.muri.carlog"
        minSdk = 26
        targetSdk = 36
        versionCode = 1
        versionName = "1.0"

        // Phones are ARM. Leaving out x86/x86_64 (emulators, a few tablets) roughly halves the APK,
        // because the bundled ML Kit OCR model ships native code per architecture.
        ndk {
            abiFilters += listOf("arm64-v8a", "armeabi-v7a")
        }
    }

    signingConfigs {
        if (signingPassword != null) {
            create("stable") {
                storeFile = rootProject.file("signing/muri-apps.p12")
                storeType = "pkcs12"
                storePassword = signingPassword
                keyAlias = "muri"
                keyPassword = signingPassword
            }
        }
    }

    buildTypes {
        getByName("debug") {
            if (signingPassword != null) signingConfig = signingConfigs.getByName("stable")
        }
        release {
            // Minification off: the Anthropic SDK and Jackson rely on reflection.
            isMinifyEnabled = false
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        compose = true
    }

    packaging {
        resources {
            // Duplicate metadata files shipped by Jackson, OkHttp and the Anthropic SDK.
            excludes += setOf(
                "/META-INF/{AL2.0,LGPL2.1}",
                "/META-INF/DEPENDENCIES",
                "/META-INF/INDEX.LIST",
                "/META-INF/LICENSE*",
                "/META-INF/NOTICE*",
                "/META-INF/versions/9/OSGI-INF/MANIFEST.MF",
            )
        }
    }
}

kotlin {
    jvmToolchain(17)
}

dependencies {
    implementation(project(":carcore"))

    val composeBom = platform("androidx.compose:compose-bom:2025.08.00")
    implementation(composeBom)
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-core")
    implementation("androidx.compose.ui:ui-tooling-preview")
    debugImplementation("androidx.compose.ui:ui-tooling")

    implementation("androidx.core:core-ktx:1.16.0")
    implementation("androidx.activity:activity-compose:1.10.1")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.9.1")
    implementation("androidx.work:work-runtime-ktx:2.10.3")
    implementation("androidx.exifinterface:exifinterface:1.4.1")
    // On-device OCR, model bundled in the APK (~4 MB): works offline and without Google Play services.
    implementation("com.google.mlkit:text-recognition:16.0.1")

    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.10.2")
    implementation("com.anthropic:anthropic-java:2.34.0")
    implementation("io.coil-kt.coil3:coil-compose:3.3.0")
}
