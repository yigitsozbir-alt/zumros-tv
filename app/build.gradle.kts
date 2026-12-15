plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
}

// The backend the app signs in to, e.g. https://tv.example.com. Not a secret: it is the
// address the app calls. Left empty, the sign-in screen asks for it.
val apiBaseUrl: String = (
    providers.gradleProperty("zumros.apiBaseUrl").orNull
        ?: providers.environmentVariable("ZUMROS_API_BASE_URL").orNull
    ).orEmpty().trim().trimEnd('/')
require(apiBaseUrl.isEmpty() || Regex("^https?://[A-Za-z0-9.-]+(:[0-9]{1,5})?(/[A-Za-z0-9._~-]+)*$").matches(apiBaseUrl)) {
    "zumros.apiBaseUrl must be a plain http(s) address without credentials, query or quotes"
}

// Release signing comes only from the environment: CI secrets or the owner's own shell
// (docs/release.md). Without it the release APK and bundle are built unsigned.
val releaseKeystore: String? = providers.environmentVariable("ZUMROS_RELEASE_KEYSTORE").orNull?.takeIf { it.isNotBlank() }

android {
    namespace = "tv.zumros.app"
    // Compose 1.13 requires compiling against API 37.1 or later.
    compileSdk {
        version = release(37) {
            minorApiLevel = 2
        }
    }

    defaultConfig {
        applicationId = "tv.zumros.app"
        minSdk = 28
        targetSdk = 37
        versionCode = 1
        versionName = "0.1.0-m1"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        buildConfigField("String", "API_BASE_URL", "\"$apiBaseUrl\"")
        // Debug builds keep the password form for tests and the showcase.
        buildConfigField("boolean", "PAIRING_ONLY", "false")
    }

    if (releaseKeystore != null) {
        signingConfigs {
            create("release") {
                storeFile = file(releaseKeystore)
                storePassword = providers.environmentVariable("ZUMROS_RELEASE_STORE_PASSWORD").get()
                keyAlias = providers.environmentVariable("ZUMROS_RELEASE_KEY_ALIAS").get()
                keyPassword = providers.environmentVariable("ZUMROS_RELEASE_KEY_PASSWORD").get()
            }
        }
    }

    buildTypes {
        release {
            // The build installed on the TV signs in only by pairing with the panel: no password form (docs/brand.md §3).
            buildConfigField("boolean", "PAIRING_ONLY", "true")
            if (releaseKeystore != null) signingConfig = signingConfigs.getByName("release")
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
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

    testOptions {
        unitTests.isReturnDefaultValues = true
        // The live scenario needs the local Worker that CI's integration job starts
        // (tools/integration/local-server.sh); other runs leave it out.
        val liveServer = providers.environmentVariable("ZUMROS_IT_BASE_URL").isPresent
        unitTests.all { test ->
            if (!liveServer) test.exclude("**/LiveServerScenarioTest*")
        }
    }

    lint {
        abortOnError = true
        checkDependencies = false
        xmlReport = true
        htmlReport = true
    }

    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
    }
}

dependencies {
    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.foundation)
    implementation(libs.compose.ui.tooling.preview)
    implementation(libs.tv.material)
    implementation(libs.activity.compose)
    implementation(libs.lifecycle.runtime.compose)
    implementation(libs.lifecycle.viewmodel.compose)
    implementation(libs.datastore.preferences)
    implementation(libs.media3.exoplayer)
    implementation(libs.media3.exoplayer.hls)
    implementation(libs.media3.datasource.okhttp)
    implementation(libs.okhttp)
    implementation(libs.kotlinx.coroutines.android)

    debugImplementation(libs.compose.ui.tooling)
    debugImplementation(libs.compose.ui.test.manifest)
    debugImplementation(libs.leakcanary)

    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.okhttp.mockwebserver)
    // Local JVM tests run against Android's mockable android.jar, whose org.json
    // methods are stubs. Use the real JSON implementation so resolver tests exercise
    // the same parsing behavior as the Android runtime.
    testImplementation("org.json:json:20250517")

    androidTestImplementation(platform(libs.compose.bom))
    androidTestImplementation(libs.compose.ui.test.junit4)
    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(libs.androidx.test.ext.junit)
    androidTestImplementation(libs.kotlinx.coroutines.test)
}
