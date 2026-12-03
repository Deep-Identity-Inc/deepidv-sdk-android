import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.kotlin.serialization)
    `maven-publish`
    signing
}

android {
    namespace = "com.deepidv.core"
    compileSdk {
        version = release(37)
    }

    defaultConfig {
        minSdk = 24
        // Shipped in the AAR and applied to the host's R8 run; see the file.
        consumerProguardFiles("consumer-rules.pro")
        // Stated, not left to the AGP default (which tracks compileSdk). 37 is
        // the highest any runtime dependency asks for: okhttp-android 5.5.0
        // ships minCompileSdk=37 (androidx.startup 34, androidx.tracing none).
        aarMetadata {
            minCompileSdk = 37
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }

    testOptions {
        targetSdk = 37
        unitTests {
            isReturnDefaultValues = true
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
            "kotlin.io.encoding.ExperimentalEncodingApi",
            "com.deepidv.InternalDeepIDVApi",
        )
    }
}

dependencies {
    // Public suspend surface lands in later stories; hosts need the coroutine
    // types on their compile classpath to call it.
    api(libs.kotlinx.coroutines.core)

    // Wire encoding and the default transport are implementation details — no
    // serializable type and no OkHttp type appears on the public surface.
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.okhttp)

    testImplementation(libs.junit)
    testImplementation(libs.kotlin.test.junit)
    testImplementation(libs.kotlinx.coroutines.test)
    // Only used to stand in for ContentResolver/Uri, whose framework methods are
    // final and therefore not subclassable in a plain JVM unit test.
    testImplementation(libs.mockito.core)
}
