import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
}

// Release signing: your own key from local.properties (releaseStoreFile, releaseStorePassword,
// releaseKeyAlias, releaseKeyPassword) or the matching CLAUDE_VOICE_* environment variables.
// Without one, release builds fall back to the debug key, which is fine for sideloading on your own phone.
val localProperties = Properties().apply {
    rootProject.file("local.properties").takeIf { it.exists() }?.inputStream()?.use { load(it) }
}
fun signingValue(property: String, env: String): String? =
    providers.environmentVariable(env).orNull ?: localProperties.getProperty(property)
val releaseStoreFile = signingValue("releaseStoreFile", "CLAUDE_VOICE_STORE_FILE")

android {
    namespace = "ai.langguard.claudeauto"
    // 37.2: the API 37 platform with its minor update (current Compose needs at least 37.1).
    compileSdk {
        version = release(37) {
            minorApiLevel = 2
        }
    }

    defaultConfig {
        applicationId = "ai.langguard.claudeauto"
        // Android 10+: showWhenLocked/turnScreenOn, RoleManager and the overlay-permission launch exemption.
        minSdk = 29
        targetSdk = 37
        // CI passes a rising number, so each build installs over the previous one.
        versionCode = providers.environmentVariable("CLAUDE_VOICE_VERSION_CODE").orNull?.toInt() ?: 4
        // The one place to change the version. A new number is what publishes a new release.
        versionName = rootProject.file("version.txt").readText().trim()
    }

    signingConfigs {
        if (releaseStoreFile != null) {
            create("release") {
                // Relative paths are relative to the project folder (where local.properties is).
                storeFile = rootProject.file(releaseStoreFile)
                storePassword = signingValue("releaseStorePassword", "CLAUDE_VOICE_STORE_PASSWORD")
                keyAlias = signingValue("releaseKeyAlias", "CLAUDE_VOICE_KEY_ALIAS")
                keyPassword = signingValue("releaseKeyPassword", "CLAUDE_VOICE_KEY_PASSWORD")
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = if (releaseStoreFile != null) {
                signingConfigs.getByName("release")
            } else {
                logger.warn("Claude Voice: no release key configured; signing the release build with the debug key.")
                signingConfigs.getByName("debug")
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

    testOptions {
        unitTests.isReturnDefaultValues = true
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
    }
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.process)
    implementation(libs.androidx.car.app)
    implementation(libs.kotlinx.coroutines.android)

    testImplementation(libs.junit)
}
