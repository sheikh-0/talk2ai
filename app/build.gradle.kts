import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
}

android {
    namespace = "app.talk2ai"
    compileSdk = 37

    defaultConfig {
        applicationId = "com.talk2ai"
        // 33: the speech recognizer takes audio the app hands it (RecognizerIntent.EXTRA_AUDIO_SOURCE),
        // which is how speech from the car's microphone reaches it.
        minSdk = 33
        targetSdk = 37
        versionCode = 16
        versionName = "0.15"
    }

    packaging {
        // GraalVM native-image configs from the Anthropic SDK; Android never reads them.
        resources.excludes += "META-INF/native-image/**"
    }

    // Upload key for Google Play, read from the git-ignored keystore.properties.
    // Without that file the release build is left unsigned.
    val uploadKey = rootProject.file("keystore.properties").takeIf { it.exists() }?.let { file ->
        Properties().apply { file.inputStream().use(::load) }
    }
    signingConfigs {
        if (uploadKey != null) {
            create("upload") {
                storeFile = file(uploadKey.getProperty("storeFile"))
                storePassword = uploadKey.getProperty("storePassword")
                keyAlias = uploadKey.getProperty("keyAlias")
                keyPassword = uploadKey.getProperty("keyPassword")
            }
        }
    }

    buildTypes {
        // Installs next to the Play copy (com.talk2ai), so testing never disturbs it.
        debug {
            applicationIdSuffix = ".debug"
        }
        release {
            // R8 strips the unused parts of the Anthropic SDK (its full build is ~80 MB of dex).
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            if (uploadKey != null) signingConfig = signingConfigs.getByName("upload")
        }
        // The shrunk release build, debug-signed under another application ID, so it installs
        // next to the Play copy for a phone test of R8's output.
        create("staging") {
            initWith(getByName("release"))
            applicationIdSuffix = ".staging"
            versionNameSuffix = "-staging"
            signingConfig = signingConfigs.getByName("debug")
            matchingFallbacks += "release"
        }
    }

    // The adb test hook (DebugTestReceiver) goes into debug and staging, never into release.
    sourceSets {
        listOf("debug", "staging").forEach { type ->
            getByName(type) {
                kotlin.directories.add("src/testHook/java")
                manifest.srcFile("src/testHook/AndroidManifest.xml")
            }
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.runtime.compose)

    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.foundation)
    implementation(libs.androidx.compose.material3)

    implementation(libs.androidx.car.app)
    implementation(libs.androidx.car.app.projected)

    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.anthropic.java)
    // ChatGPT and Gemini are called over plain HTTP: their SDKs would add far more than these two.
    implementation(libs.okhttp)
    implementation(libs.vosk) { isTransitive = false }
    implementation(libs.jna) { artifact { type = "aar" } }
    implementation(libs.kotlinx.serialization.json)

    add("testDebugImplementation", libs.robolectric)
    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
}
