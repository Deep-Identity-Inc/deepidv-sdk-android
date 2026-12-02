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
        // The liveness credential types are built on java.time, which only
        // arrives in the platform at API 26. Desugaring is what keeps minSdk 24
        // honest now that those types are constructed on every check.
        isCoreLibraryDesugaringEnabled = true
    }

    buildFeatures {
        compose = true
    }

    testOptions {
        targetSdk = 37
        unitTests {
            // The capture models and the analyzers are plain Kotlin, but a few
            // of their collaborators touch framework stubs on construction.
            // Returning defaults keeps those calls from throwing in a JVM test.
            isReturnDefaultValues = true
        }
    }

    lint {
        targetSdk = 37
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_11)
        optIn.addAll(
            "kotlin.time.ExperimentalTime",
            "kotlinx.coroutines.ExperimentalCoroutinesApi",
            "com.deepidv.InternalDeepIDVApi",
        )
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

    // The camera stack is an implementation detail: no CameraX type appears on
    // the public surface, and the capture models only ever see the controller
    // interface in front of it.
    implementation(libs.androidx.camera.core)
    implementation(libs.androidx.camera.camera2)
    implementation(libs.androidx.camera.lifecycle)
    implementation(libs.androidx.camera.view)

    // The permission launcher and the back handler, plus the lifecycle owner the
    // camera binds its use cases to.
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)

    // The liveness detector and the AWS credential types it is handed. The only
    // third-party UI dependency the SDK takes, confined to three files under
    // `ui/liveness/amplify`, and absent from the public surface.
    implementation(libs.amplify.ui.liveness)

    // Material3 comes with the detector but only at runtime, and its own screens
    // read the ambient colour scheme. Declaring it here is what lets the one
    // file that hosts the detector hand it deepidv's colours instead of
    // Material's defaults.
    implementation(libs.androidx.compose.material3)

    coreLibraryDesugaring(libs.desugar.jdk.libs)

    testImplementation(libs.junit)
    testImplementation(libs.kotlin.test.junit)
    testImplementation(libs.kotlinx.coroutines.test)
}
