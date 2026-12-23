plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
}

val sourceOnlyBuild = providers.gradleProperty("diplaySourceOnly").orNull?.toBooleanStrictOrNull() == true
val carAbiOnly = providers.gradleProperty("diplayCarAbiOnly").orNull?.toBooleanStrictOrNull() == true
val enableR8Shrinking = providers.gradleProperty("diplayEnableR8").orNull?.toBooleanStrictOrNull() == true

// Camry 8.5G 1.000152_1 whitelist slot: default com.tencent.mm (replaces unused CarLife 4.0.0),
// optional jp.pioneer.ceam.test. Never overwrite FengYunYX (com.gtmc.app.fengyunyx.b819).
val targetApplicationId = providers.gradleProperty("diplayApplicationId")
    .orNull?.trim()?.takeIf { it.isNotEmpty() } ?: "com.tencent.mm"

check(targetApplicationId != "com.gtmc.app.fengyunyx.b819") {
    "Forbidden applicationId com.gtmc.app.fengyunyx.b819: would overwrite FengYunYX 1.4.4."
}
check(targetApplicationId in setOf("com.tencent.mm", "jp.pioneer.ceam.test")) {
    "Unsupported diplayApplicationId=$targetApplicationId; allowed Camry whitelist slots are com.tencent.mm or jp.pioneer.ceam.test."
}

// Optional local-only input. Source-only and CI builds contain no accessory identity.
val localAuthenticationAssets = if (sourceOnlyBuild) {
    null
} else {
    providers.environmentVariable("DIPLAY_AUTH_ASSETS_DIR")
        .orNull?.let { file(it).canonicalFile }
        ?: rootProject.file(".private/runtime-assets").takeIf {
            it.resolve("offline-mfi/identity.pk8").isFile && it.resolve("offline-mfi/certificate.p7b").isFile
        }?.canonicalFile
}

android {
    namespace = "com.shilapi.xcertplay"
    compileSdk {
        version = release(37)
    }

    defaultConfig {
        applicationId = targetApplicationId
        minSdk = 24
        targetSdk = 37
        versionCode = 41
        versionName = "0.2.22-camry"

        ndk {
            if (carAbiOnly) {
                abiFilters += listOf("armeabi-v7a")
            } else {
                abiFilters += listOf("arm64-v8a", "armeabi-v7a")
            }
        }
    }

    androidResources {
        localeFilters += listOf("en", "zh-rCN")
    }

    packaging {
        jniLibs {
            useLegacyPackaging = true
        }
        resources {
            excludes += "org/bouncycastle/pqc/**"
        }
    }

    localAuthenticationAssets?.let { sourceSets.getByName("main").assets.srcDir(it) }

    signingConfigs {
        create("release") {
            storeFile = file(
                providers.environmentVariable("ANDROID_KEYSTORE_PATH")
                    .getOrElse("missing-release-keystore.jks"),
            )
            storePassword = providers.environmentVariable("ANDROID_KEYSTORE_PASSWORD").getOrElse("")
            keyAlias = providers.environmentVariable("ANDROID_KEY_ALIAS").getOrElse("")
            keyPassword = providers.environmentVariable("ANDROID_KEY_PASSWORD").getOrElse("")
        }
    }

    buildTypes {
        debug {
            // No applicationIdSuffix (.hudtest removed) so /system/etc/whitelistapps.txt accepts the APK.
            versionNameSuffix = "-debug"
        }
        release {
            isMinifyEnabled = enableR8Shrinking
            isShrinkResources = enableR8Shrinking
            if (enableR8Shrinking) {
                proguardFiles(
                    getDefaultProguardFile("proguard-android-optimize.txt"),
                    "proguard-rules.pro",
                )
            }
            signingConfig = signingConfigs.getByName("release")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }

    buildFeatures {
        compose = true
    }
}

dependencies {
    implementation(platform(libs.androidx.compose.bom))
    implementation(project(":common"))
    implementation(project(":shared"))
    implementation(project(":pioneer-adapter"))
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    debugImplementation(libs.androidx.compose.ui.tooling)
}

// No implicit import. Only the two explicitly selected local runtime assets are allowed.
val credentialAssets = files(android.sourceSets.flatMap { source ->
    source.assets.directories.map { directory ->
        fileTree(directory) {
            include(
                "**/offline-mfi/**", "**/*.pk8", "**/*.p7b", "**/*.key",
                "**/*.pem", "**/*.p12", "**/*.pfx", "**/*.jks", "**/*.keystore",
            )
        }
    }
})

val rejectBundledCredentials by tasks.registering {
    group = "verification"
    description = "Reject unexpected credential files in APK assets."
    val filesToCheck = credentialAssets
    val allowed = localAuthenticationAssets?.let { dir ->
        listOf("identity.pk8", "certificate.p7b").map { dir.resolve("offline-mfi/$it").canonicalFile }.toSet()
    } ?: emptySet()
    inputs.files(filesToCheck)
    doLast {
        check(allowed.all { it.isFile }) { "Explicit local authentication assets are incomplete" }
        val unexpected = filesToCheck.files.filter { it.canonicalFile !in allowed }
        check(unexpected.isEmpty()) { "Unexpected credential files in APK assets" }
    }
}
tasks.named("preBuild") { dependsOn(rejectBundledCredentials) }

// Car-test packages must be standalone. Keep ordinary source/CI builds identity-free.
val verifyStandaloneAuthentication by tasks.registering {
    group = "verification"
    description = "Require the explicit runtime authentication input for a standalone car-test APK."
    val directory = localAuthenticationAssets
    doLast {
        check(!sourceOnlyBuild) { "Cannot build standalone car package with -PdiplaySourceOnly=true." }
        check(directory != null) {
            "Standalone car builds require DIPLAY_AUTH_ASSETS_DIR or .private/runtime-assets; assembleDebug alone is source-only."
        }
        check(listOf("identity.pk8", "certificate.p7b").all {
            directory.resolve("offline-mfi/$it").let { file -> file.isFile && file.length() > 0 }
        }) { "Standalone CarPlay authentication files are missing or empty" }
    }
}
tasks.named("preBuild") { mustRunAfter(verifyStandaloneAuthentication) }

tasks.register("assembleStandaloneDebug") {
    group = "build"
    description = "Build a standalone car-test Debug APK with explicitly provisioned authentication."
    dependsOn(verifyStandaloneAuthentication, "assembleDebug")
}

tasks.register("assembleStandaloneRelease") {
    group = "build"
    description = "Build a standalone car-test Release APK with explicitly provisioned authentication."
    dependsOn(verifyStandaloneAuthentication, "assembleRelease")
}
