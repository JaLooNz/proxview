plugins {
    alias(libs.plugins.kotlin.multiplatform)
}

// Pure Kotlin, no user interface and nothing of a platform. Android takes the JVM classes
kotlin {
    jvmToolchain(libs.versions.jvm.get().toInt())
    jvm()
    iosArm64()
    iosSimulatorArm64()

    sourceSets {
        commonMain.dependencies {
            api(libs.coroutines)
        }
        commonTest.dependencies {
            implementation(kotlin("test"))
        }
    }
}
