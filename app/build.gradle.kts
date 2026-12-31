import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
    id("com.github.triplet.play")
}

val keystoreProperties = Properties().apply {
    val file = rootProject.file("keystore.properties")
    if (file.exists()) load(file.inputStream())
}

android {
    namespace = "com.bartokplayer"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.bartokplayer"
        minSdk = 26
        targetSdk = 36
        versionCode = 8
        versionName = "1.7"

        // Address of the server that recognises works (BartokAI, folder "server"), for example
        // ./gradlew assembleDebug -PbartokServer=http://192.168.1.10:8000 — empty: not used.
        val server = providers.gradleProperty("bartokServer").getOrElse("").trimEnd('/')
        buildConfigField("String", "SERVER_URL", "\"$server\"")
    }

    signingConfigs {
        create("release") {
            storeFile = file(keystoreProperties.getProperty("storeFile", ""))
            storePassword = keystoreProperties.getProperty("storePassword", "")
            keyAlias = keystoreProperties.getProperty("keyAlias", "")
            keyPassword = keystoreProperties.getProperty("keyPassword", "")
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = signingConfigs.getByName("release")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    testOptions {
        // JVM unit tests run against android.jar stubs; let android.util.Log (via DebugLogger) no-op.
        unitTests.isReturnDefaultValues = true
    }
}

// Google Play publishing (Gradle Play Publisher):
//   ./gradlew publishReleaseBundle --track internal   (or alpha / beta / production)
// uploads the signed release bundle with the notes in src/main/play/release-notes/hu-HU/.
// Needs a Play Developer API service-account key in play-service-account.json (gitignored).
play {
    serviceAccountCredentials.set(rootProject.file("play-service-account.json"))
    defaultToAppBundles.set(true)
}

dependencies {
    // Compose
    val composeBom = platform("androidx.compose:compose-bom:2024.11.00")
    implementation(composeBom)
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-tooling-preview")
    debugImplementation("androidx.compose.ui:ui-tooling")

    // Android
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.7")

    // Media3 (ExoPlayer) — handles MP3, OGG Vorbis, OGG Opus, AAC, etc.
    implementation("androidx.media3:media3-exoplayer:1.5.1")
    implementation("androidx.media3:media3-session:1.5.1")

    // Guava (for ListenableFuture used by Media3)
    implementation("com.google.guava:guava:33.3.1-android")

    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303")   // the real one; android.jar only has stubs
}
