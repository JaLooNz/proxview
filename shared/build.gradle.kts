import org.jetbrains.compose.desktop.application.dsl.TargetFormat

plugins {
    alias(libs.plugins.android.kotlin.multiplatform.library)
    alias(libs.plugins.compose)
    alias(libs.plugins.compose.compiler)
    alias(libs.plugins.kotlin.multiplatform)
}

kotlin {
    jvmToolchain(libs.versions.jvm.get().toInt())

    android {
        namespace = "proxview.app"
        compileSdk = libs.versions.android.compile.get().toInt()
        minSdk = libs.versions.android.min.get().toInt()
    }
    jvm()
    listOf(iosArm64(), iosSimulatorArm64()).forEach {
        it.binaries.framework {
            baseName = "Shared"
            isStatic = true
            binaryOption("bundleId", "io.github.jaloonz.proxview.shared")
        }
    }

    sourceSets {
        all {
            languageSettings.optIn("kotlin.uuid.ExperimentalUuidApi")
            languageSettings.optIn("com.juul.kable.ExperimentalApi")
        }
        commonMain.dependencies {
            api(projects.core)
            implementation(compose.runtime)
            implementation(compose.foundation)
            implementation(compose.material3)
            implementation(compose.ui)
            implementation(libs.compose.backhandler)
            implementation(libs.kable)
            implementation(libs.ktor.network)
        }
        androidMain.dependencies {
            implementation(libs.androidx.core)
            implementation(libs.compose.activity)
            implementation(libs.coroutines.android)
            implementation(libs.kable.permissions)
        }
        jvmMain.dependencies {
            implementation(compose.desktop.currentOs)
            implementation(libs.coroutines.swing)
            implementation(libs.jserialcomm)
        }
        jvmTest.dependencies {
            implementation(kotlin("test-junit"))
            implementation(compose.desktop.uiTestJUnit4)
        }
    }
}

// The pictures of the tests, so they come out of the build cache as well
tasks.named<Test>("jvmTest") {
    outputs.dir(layout.buildDirectory.dir("screenshots")).withPropertyName("screenshots")
}

// The Bluetooth program for Windows, if it was built before: cargo build --release in native/windows-ble
tasks.named<ProcessResources>("jvmProcessResources") {
    from(rootProject.file("native/windows-ble/target/release/proxview-ble.exe")) { into("windows") }
}

compose.desktop {
    application {
        mainClass = "proxview.app.MainKt"
        nativeDistributions {
            targetFormats(TargetFormat.Msi, TargetFormat.Deb)
            packageName = "ProxView"
            packageVersion = providers.gradleProperty("proxview.version").get()
            description = "HF captures of a Proxmark 5, live"
            licenseFile.set(rootProject.file("LICENSE.txt"))
            includeAllModules = true
            windows {
                menu = true
                shortcut = true
                upgradeUuid = "6f0c5a3e-6b8e-4d0b-9b8f-3b1a6f6f5b21"
            }
            linux {
                packageName = "proxview"
                menuGroup = "Development"
            }
        }
    }
}
