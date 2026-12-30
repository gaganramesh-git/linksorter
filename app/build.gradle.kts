plugins {
    id("com.android.application")
    kotlin("android")
    kotlin("plugin.compose")
}

android {
    namespace = "linksorter.app"
    compileSdk = 34

    defaultConfig {
        applicationId = "io.github.linksorter"
        minSdk = 26
        targetSdk = 34
        versionCode = 1
        versionName = "0.1.0"
        ndk { abiFilters += listOf("arm64-v8a", "x86_64") } // the model runtime is 20 MB per processor type
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures { compose = true }

    androidResources { noCompress += "onnx" } // so the model can be read straight from the APK

    testOptions {
        unitTests.isIncludeAndroidResources = true
        unitTests.all { it.forkEvery = 1 } // the model's native code can only be loaded once per process
    }

    lint {
        abortOnError = true
        warningsAsErrors = false
    }
}

kotlin { jvmToolchain(17) }

dependencies {
    implementation(project(":core"))
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.activity:activity-compose:1.9.2")
    implementation("androidx.work:work-runtime-ktx:2.9.1")
    implementation(platform("androidx.compose:compose-bom:2024.09.03"))
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.material:material-icons-core") // the ⋮ icon; version from the BOM
    implementation("com.microsoft.onnxruntime:onnxruntime-android:1.32.0") // runs the language model on the phone
    testImplementation("com.microsoft.onnxruntime:onnxruntime:1.32.0") // the same, for tests on a laptop
    testImplementation("junit:junit:4.13.2")
    // Runs the database and screens on a laptop, so tests need no emulator.
    testImplementation("org.robolectric:robolectric:4.13")
    testImplementation("androidx.test:core:1.6.1")
    testImplementation("androidx.work:work-testing:2.9.1")
    testImplementation(platform("androidx.compose:compose-bom:2024.09.03"))
    testImplementation("androidx.compose.ui:ui-test-junit4")
}
