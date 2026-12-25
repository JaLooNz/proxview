plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.compose.compiler)
}

android {
    namespace = "proxview.android"
    compileSdk = libs.versions.android.compile.get().toInt()

    defaultConfig {
        applicationId = "io.github.jaloonz.proxview"
        minSdk = libs.versions.android.min.get().toInt()
        targetSdk = libs.versions.android.target.get().toInt()
        versionCode = 1
        versionName = providers.gradleProperty("proxview.version").get()
    }
    // A key of your own makes updates possible: the four values in the environment, see docs/BUILDING.md
    val store = System.getenv("PROXVIEW_KEYSTORE")
    if (!store.isNullOrEmpty()) {
        signingConfigs.create("own") {
            storeFile = file(store)
            storePassword = System.getenv("PROXVIEW_KEYSTORE_PASSWORD")
            keyAlias = System.getenv("PROXVIEW_KEY_ALIAS")
            keyPassword = System.getenv("PROXVIEW_KEY_PASSWORD")
        }
    }
    buildTypes {
        release {
            signingConfig = signingConfigs.findByName("own") ?: signingConfigs.getByName("debug")
        }
    }
    packaging {
        resources.excludes += "/META-INF/{AL2.0,LGPL2.1,INDEX.LIST,DEPENDENCIES}"
    }
    buildFeatures.compose = true
}

dependencies {
    implementation(projects.shared)
    implementation(libs.androidx.core)
    implementation(libs.compose.activity)
}
