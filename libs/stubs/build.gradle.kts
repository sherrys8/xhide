plugins {
    alias(libs.plugins.android.base)
    alias(libs.plugins.android.library)
}

android {
    namespace = "dev.sherry.xhide.stubs"

    compileSdk = libs.versions.compileSdk.get().toInt()

    defaultConfig {
        minSdk = libs.versions.minSdk.get().toInt()
    }

    compileOptions {
        val jdk = libs.versions.jdk.get().toInt()
        sourceCompatibility = JavaVersion.toVersion(jdk)
        targetCompatibility = JavaVersion.toVersion(jdk)
    }
}

dependencies {
    compileOnly(libs.androidx.annotation)
}
