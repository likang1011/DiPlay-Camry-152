plugins {
    id("com.android.library")
    alias(libs.plugins.kotlin.compose)
}

val enableParkingVideo = providers.gradleProperty("diplayEnableParkingVideo").orNull?.toBooleanStrictOrNull() == true

android {
    namespace = "com.shilapi.xcertplay.host"
    compileSdk {
        version = release(37)
    }

    defaultConfig {
        minSdk = 24
    }

    sourceSets {
        getByName("main") {
            val videoDir = if (enableParkingVideo) "src/parkingVideo/java" else "src/p0NoParkingVideo/java"
            java.directories.add(videoDir)
            kotlin.directories.add(videoDir)
        }
        getByName("test") {
            if (enableParkingVideo) {
                java.directories.add("src/parkingVideoTest/java")
                kotlin.directories.add("src/parkingVideoTest/java")
            }
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }

    buildFeatures {
        compose = true
    }

    testOptions {
        unitTests.isIncludeAndroidResources = true
        unitTests.all { it.maxHeapSize = "2g" }
    }
}

dependencies {
    api(project(":shared"))
    implementation(project(":pioneer-adapter"))
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    // Pure offline P0 build: WorkManager removed; media3-exoplayer gated behind -PdiplayEnableParkingVideo=true.
    if (enableParkingVideo) {
        implementation(libs.androidx.media3.exoplayer)
        implementation(libs.androidx.media3.exoplayer.hls)
        implementation(libs.androidx.media3.ui)
    }
    implementation(libs.zxing.core)
    testImplementation(libs.junit)
    testImplementation("org.robolectric:robolectric:4.17")
    testImplementation("org.mockito:mockito-core:5.20.0")
    testImplementation(libs.jmdns)
}
