plugins {
    id("com.android.library")
}

val carAbiOnly = providers.gradleProperty("diplayCarAbiOnly").orNull?.toBooleanStrictOrNull() == true
val enableHudFilterAssets = providers.gradleProperty("diplayEnableHudFilterAssets").orNull?.toBooleanStrictOrNull() ?: true

android {
    namespace = "com.shilapi.xcertplay.pioneer"
    compileSdk = 37

    buildFeatures {
        buildConfig = true
    }

    buildTypes {
        debug {
            buildConfigField("boolean", "DEBUG_DIAGNOSTICS", "true")
            manifestPlaceholders["debugDiagnosticsEnabled"] = "true"
        }
        release {
            buildConfigField("boolean", "DEBUG_DIAGNOSTICS", "false")
            manifestPlaceholders["debugDiagnosticsEnabled"] = "false"
        }
    }

    defaultConfig {
        minSdk = 24
        consumerProguardFiles("consumer-rules.pro")
        ndk {
            if (carAbiOnly) {
                abiFilters += listOf("armeabi-v7a")
            } else {
                abiFilters += listOf("arm64-v8a", "armeabi-v7a")
            }
        }
        externalNativeBuild {
            cmake {
                cFlags += listOf("-O3", "-mtune=cortex-a9", "-mfpu=neon")
            }
        }
    }

    ndkVersion = "27.2.12479018"

    externalNativeBuild {
        cmake {
            path = file("src/main/cpp/CMakeLists.txt")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }

    testOptions {
        unitTests.isIncludeAndroidResources = true
    }
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.process)
    implementation(libs.tukaani.xz)
    compileOnly(project(":pioneer-ceam-stubs"))
    testImplementation(libs.junit)
    testImplementation("org.robolectric:robolectric:4.17")
}

abstract class PioneerGeneratedAssets : Exec() {
    @get:org.gradle.api.tasks.OutputDirectory
    abstract val assetsDirectory: org.gradle.api.file.DirectoryProperty
}

val pythonExe = run {
    val isWindows = System.getProperty("os.name").lowercase().contains("windows")
    if (isWindows) {
        val localAppData = System.getenv("LOCALAPPDATA")
        val candidates = listOfNotNull(
            localAppData?.let { file("$it\\Python\\bin\\python.exe") },
            localAppData?.let { file("$it\\Python\\bin\\python3.exe") },
        )
        candidates.firstOrNull { it.isFile }?.absolutePath ?: "py"
    } else {
        "python3"
    }
}

val buildPioneerHudFilterAssets by tasks.registering(PioneerGeneratedAssets::class) {
    inputs.files(fileTree("src/main/hud-filter"), file("scripts/build-hud-filter-assets.py"))
    assetsDirectory.set(layout.buildDirectory.dir("generated/hud-filter-assets"))
    commandLine(pythonExe, file("scripts/build-hud-filter-assets.py").absolutePath)
}

if (enableHudFilterAssets) {
    androidComponents.onVariants { variant ->
        variant.sources.assets?.addGeneratedSourceDirectory(buildPioneerHudFilterAssets) { it.assetsDirectory }
    }
}
