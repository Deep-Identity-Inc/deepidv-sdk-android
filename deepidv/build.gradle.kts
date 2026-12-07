import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.kotlin.compose)
    `maven-publish`
    signing
}

// The documentation screenshots (tools/render-doc-screenshots.sh) render the
// real screens under Robolectric. They live in src/docsScreenshots and join
// the unit tests only with -PdocsScreenshots: without it, the unit tests, lint
// and the published AAR are exactly as they were.
val docsScreenshots = providers.gradleProperty("docsScreenshots").isPresent

android {
    namespace = "com.deepidv"
    compileSdk {
        version = release(37)
    }

    defaultConfig {
        minSdk = 24
        // Shipped in the AAR and applied to the host's R8 run; see the file.
        consumerProguardFiles("consumer-rules.pro")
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
        unitTests {
            // The capture models and the analyzers are plain Kotlin, but a few
            // of their collaborators touch framework stubs on construction.
            // Returning defaults keeps those calls from throwing in a JVM test.
            isReturnDefaultValues = true
            // Robolectric needs the merged resources and manifest, for the
            // screenshots only.
            isIncludeAndroidResources = docsScreenshots
        }
    }

    lint {
        targetSdk = 37
    }

    // One published variant, with the sources and javadoc jars Maven Central
    // requires. POM fields and repositories are set in the root build script.
    publishing {
        singleVariant("release") {
            withSourcesJar()
            withJavadocJar()
        }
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
    // Run state survives configuration changes.
    implementation(libs.androidx.lifecycle.viewmodel.compose)

    // Face framing for the selfie, liveness and faceProbe. The bundled model
    // ships inside the APK: it works offline and without Google Play services
    // (spec §2.3). Never swap in the unbundled play-services-mlkit artifact.
    implementation(libs.mlkit.face.detection)

    testImplementation(libs.junit)
    testImplementation(libs.kotlin.test.junit)
    testImplementation(libs.kotlinx.coroutines.test)

    if (docsScreenshots) {
        testImplementation(libs.robolectric)
        testImplementation(libs.roborazzi)
        testImplementation(libs.roborazzi.compose)
        testImplementation(platform(libs.androidx.compose.bom))
        testImplementation(libs.androidx.compose.ui.test.junit4)
        testImplementation(libs.androidx.compose.ui.test.manifest)
    }
}

if (docsScreenshots) {
    androidComponents.onVariants { variant ->
        variant.hostTests.values.forEach { it.sources.kotlin?.addStaticSourceDirectory("src/docsScreenshots/kotlin") }
    }
    tasks.withType<Test>().configureEach {
        // Only the screenshot renders run, every time, writing where the script says.
        filter.includeTestsMatching("com.deepidv.docs.*")
        outputs.upToDateWhen { false }
        maxHeapSize = "4g"
        systemProperty("roborazzi.test.record", "true")
        systemProperty("robolectric.graphicsMode", "NATIVE")
        systemProperty("robolectric.pixelCopyRenderMode", "hardware")
        systemProperty(
            "deepidv.docs.out",
            providers.gradleProperty("docsScreenshotsOut")
                .orElse(layout.buildDirectory.dir("doc-screenshots/raw").map { it.asFile.absolutePath })
                .get(),
        )
    }
}
