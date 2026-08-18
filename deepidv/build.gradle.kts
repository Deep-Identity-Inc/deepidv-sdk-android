import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.kotlin.compose)
}

android {
    namespace = "com.deepidv"
    compileSdk {
        version = release(37)
    }

    defaultConfig {
        minSdk = 24
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }

    buildFeatures {
        compose = true
    }

    testOptions {
        targetSdk = 37
    }

    lint {
        targetSdk = 37
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_11)
    }
}

dependencies {
    // Hosts depend on this module alone; the client, config, errors and file
    // input types arrive transitively. Core's `internal` symbols stay hidden to
    // the host because Kotlin `internal` does not cross a module boundary.
    api(project(":deepidv-core"))

    // Compose types appear in the public composable signatures (Modifier) and in
    // the design tokens (Color, Dp, TextStyle), so they must be `api`.
    api(platform(libs.androidx.compose.bom))
    api(libs.androidx.compose.runtime)
    api(libs.androidx.compose.ui)
    api(libs.androidx.compose.foundation)

    testImplementation(libs.junit)
    testImplementation(libs.kotlin.test.junit)
}
