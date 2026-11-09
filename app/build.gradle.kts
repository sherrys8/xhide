import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import org.jetbrains.kotlin.gradle.tasks.KotlinCompile

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
}

fun commitCount(): Int = providers.exec {
    commandLine("git", "rev-list", "--count", "HEAD")
}.standardOutput.asText.get().trim().toIntOrNull() ?: 1

fun gitHash(): String = providers.exec {
    commandLine("git", "rev-parse", "--short=8", "HEAD")
}.standardOutput.asText.get().trim().ifEmpty { "unknown" }

android {
    namespace = libs.versions.namespace.get()
    compileSdk {
        version = release(libs.versions.compileSdk.get().toInt()) {
            minorApiLevel = libs.versions.compileSdkMinor.get().toInt()
        }
    }

    defaultConfig {
        applicationId = libs.versions.namespace.get()
        minSdk = libs.versions.minSdk.get().toInt()
        targetSdk = libs.versions.targetSdk.get().toInt()
        versionCode = commitCount()
        versionName = "git+${gitHash()}"

        ndk {
            abiFilters += "arm64-v8a"
        }

        buildConfigField("String", "COMMIT_HASH", "\"${gitHash()}\"")
        buildConfigField("String", "TAG", "\"xhide\"")
    }

    // Leading underscores: an unqualified `storeFile` inside the signing block would otherwise be
    // ambiguous between the local and the SigningConfig property.
    val _storeFile = System.getenv("XHIDE_KEYSTORE_FILE")
    val _storePassword = System.getenv("XHIDE_KEYSTORE_PASSWORD")
    val _keyAlias = System.getenv("XHIDE_KEY_ALIAS")
    val _keyPassword = System.getenv("XHIDE_KEY_PASSWORD")
    val hasKeystore = listOf(_storeFile, _storePassword, _keyAlias, _keyPassword).all { !it.isNullOrEmpty() }

    if (hasKeystore) {
        signingConfigs {
            create("release") {
                storeFile = file(_storeFile)
                storePassword = _storePassword
                keyAlias = _keyAlias
                keyPassword = _keyPassword
                enableV1Signing = false
                enableV2Signing = true
                enableV3Signing = true
                enableV4Signing = true
            }
        }
    }

    buildTypes {
        release {
            // Shrink-only, no obfuscation: DexResolve cache keys are runtime KProperty names and the
            // xposed entry is loaded by name from java_init.list, so we strip unused classes first
            // while keeping every name stable; renaming can only be caught on device, not in CI.
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
            signingConfig = if (hasKeystore) {
                signingConfigs.getByName("release")
            } else {
                signingConfigs.getByName("debug")
            }
        }
    }

    compileOptions {
        val jdk = libs.versions.jdk.get().toInt()
        sourceCompatibility = JavaVersion.toVersion(jdk)
        targetCompatibility = JavaVersion.toVersion(jdk)
    }

    @Suppress("UnstableApiUsage")
    androidResources {
        localeFilters += setOf("zh-rCN")
        // The settings UI is rendered inside WeChat's process, where the host already owns 0x7f;
        // module ids must live in a different package or they silently resolve to host resources.
        // 0x69 was not enough: WeChat also loads a package with that id, and AssetManager resolves an
        // id by walking every package that claims it, so about a quarter of our string ids landed on
        // that package's file-based entries and getString handed back paths like res/HQ.xml.
        additionalParameters += listOf("--allow-reserved-package-id", "--package-id", "0x64")
    }

    buildFeatures {
        resValues = false
        compose = true
        buildConfig = true
    }

    packaging {
        jniLibs {
            // Load-bearing: the injected process loads dexkit/mmkv by absolute path out of the
            // installed lib/arm64 directory, so the libraries must be extracted, not embedded.
            useLegacyPackaging = true
        }
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
            merges += "META-INF/xposed/*"
        }
    }
}

tasks.withType<KotlinCompile>().configureEach {
    compilerOptions {
        jvmTarget.set(JvmTarget.fromTarget(libs.versions.jdk.get()))
    }
}

dependencies {
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.foundation)
    implementation(libs.androidx.compose.material3)
    implementation(libs.kotlinx.serialization.json)

    implementation(libs.mmkv)
    implementation(libs.dexkit)
    implementation(libs.dexmaker)
    implementation(libs.hiddenapibypass)
    implementation(project(":libs:reflekt"))

    compileOnly(libs.libxposed.api)
    compileOnly(project(":libs:stubs"))
}
