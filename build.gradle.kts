import kotlinx.validation.KotlinApiBuildTask
import kotlinx.validation.KotlinApiCompareTask
import org.jetbrains.kotlin.gradle.tasks.KotlinCompile

// Top-level build file where you can add configuration options common to all sub-projects/modules.
plugins {
    alias(libs.plugins.android.library) apply false
    alias(libs.plugins.kotlin.serialization) apply false
    alias(libs.plugins.kotlin.compose) apply false
    alias(libs.plugins.binary.compatibility.validator)
}

val INTERNAL_API_MARKER = "com.deepidv.InternalDeepIDVApi"

/**
 * Removes from a dump what the validator keeps but a host cannot use:
 * - the Compose compiler's public `ComposableSingletons$…Kt` lambda holders,
 *   whose member names change with any edit to their file;
 * - nested classes of an @InternalDeepIDVApi class. The marker hides the outer
 *   class but the validator does not carry it to nested ones, while Kotlin
 *   still requires the opt-in to name them.
 */
object ApiDumpPruner {
    fun prune(dump: File) {
        val blocks = dump.readText().split("\n\n").filter { it.isNotBlank() }
        fun className(block: String) = block.lineSequence().first().substringAfter("class ").substringBefore(" ")
        var kept = blocks.filterNot { "/ComposableSingletons$" in className(it) }
        while (true) {
            val names = kept.map(::className).toSet()
            val next = kept.filter { block ->
                val name = className(block)
                "$" !in name || name.substringBeforeLast("$") in names
            }
            if (next.size == kept.size) break
            kept = next
        }
        dump.writeText(kept.joinToString("\n\n", postfix = "\n\n"))
    }
}


// Coordinates and the POM fields both SDK modules share. Each module applies
// `maven-publish` and `signing` and names itself with POM_NAME / POM_DESCRIPTION
// in its own gradle.properties; everything else is set here, once.
subprojects {
    group = providers.gradleProperty("GROUP").get()
    version = providers.gradleProperty("VERSION_NAME").get()

    // The committed dumps in <module>/api/ are the public API hosts see;
    // `apiCheck` fails when the code drifts from them, `apiDump` rewrites them.
    // Symbols behind the @InternalDeepIDVApi opt-in are public in bytecode only
    // so the two modules can share them; they are left out of the dumps.
    //
    // Neither KGP's own `abiValidation` nor the validator plugin finds the
    // compiled classes of a module on AGP's built-in Kotlin (no
    // `org.jetbrains.kotlin.android` plugin is applied), so the plugin supplies
    // only its task types and runtime classpath, wired here to the release
    // compilation.
    pluginManager.withPlugin("com.android.library") {
        val dumpFile = layout.projectDirectory.file("api/${project.name}.api")
        val apiBuild = tasks.register<KotlinApiBuildTask>("apiBuild") {
            description = "Builds the public API dump of the release variant."
            inputClassesDirs.from({ tasks.named<KotlinCompile>("compileReleaseKotlin").flatMap { it.destinationDirectory } })
            outputApiFile.set(layout.buildDirectory.file("api/${project.name}.api"))
            runtimeClasspath.from(configurations.named("bcv-rt-jvm-cp-resolver"))
            nonPublicMarkers.add(INTERNAL_API_MARKER)
            doLast { ApiDumpPruner.prune(outputApiFile.get().asFile) }
        }
        val apiCheck = tasks.register<KotlinApiCompareTask>("apiCheck") {
            group = "verification"
            description = "Fails when the public API differs from the committed dump in api/."
            projectApiFile.set(dumpFile)
            generatedApiFile.set(apiBuild.flatMap { it.outputApiFile })
        }
        tasks.register<Copy>("apiDump") {
            description = "Rewrites the committed public API dump in api/."
            from(apiBuild.flatMap { it.outputApiFile })
            into(layout.projectDirectory.dir("api"))
        }
        tasks.named("check") { dependsOn(apiCheck) }
        // The plugin adds this itself only when it recognises a Kotlin plugin.
        dependencies.add("bcv-rt-jvm-cp", libs.kotlin.metadata.jvm)
    }

    pluginManager.withPlugin("maven-publish") {
        val publishing = extensions.getByType<PublishingExtension>()

        // A module's own gradle.properties is a project property, which the
        // providers API does not see.
        val pomName = findProperty("POM_NAME") as String?
        val pomDescription = findProperty("POM_DESCRIPTION") as String?

        // AGP creates the `release` component once the variant exists.
        components.matching { it.name == "release" }.all {
            val component = this
            publishing.publications.register<MavenPublication>("release") {
                from(component)
                pom {
                    name.set(pomName)
                    description.set(pomDescription)
                    url.set("https://github.com/Deep-Identity-Inc/deepidv-sdk-android")
                    licenses {
                        license {
                            name.set("MIT License")
                            url.set("https://opensource.org/licenses/MIT")
                            distribution.set("repo")
                        }
                    }
                    developers {
                        developer {
                            id.set("deepidv")
                            name.set("Deep Identity Inc.")
                            url.set("https://github.com/Deep-Identity-Inc")
                        }
                    }
                    scm {
                        url.set("https://github.com/Deep-Identity-Inc/deepidv-sdk-android")
                        connection.set("scm:git:https://github.com/Deep-Identity-Inc/deepidv-sdk-android.git")
                        developerConnection.set("scm:git:ssh://git@github.com/Deep-Identity-Inc/deepidv-sdk-android.git")
                    }
                }
            }
        }

        // The remote repository exists only when its URL is supplied, e.g. in
        // ~/.gradle/gradle.properties. Nothing here names a real host. Gradle
        // reads its credentials, `deepidvUsername` and `deepidvPassword`, only
        // when a task publishes to it.
        val remoteUrl = providers.gradleProperty("deepidvMavenUrl").orNull
        if (remoteUrl != null) {
            publishing.repositories.maven {
                name = "deepidv"
                url = uri(remoteUrl)
                credentials(PasswordCredentials::class)
            }
        }
    }

    pluginManager.withPlugin("signing") {
        // Signing is required, and happens, only when a key is supplied.
        // `useInMemoryPgpKeys` takes plain strings, so the key is read while
        // the build is configured; there is no lazy overload.
        val signingKey = providers.gradleProperty("signingInMemoryKey").orNull
        if (signingKey != null) {
            extensions.configure<SigningExtension> {
                useInMemoryPgpKeys(
                    providers.gradleProperty("signingInMemoryKeyId").orNull,
                    signingKey,
                    providers.gradleProperty("signingInMemoryKeyPassword").orNull,
                )
                sign(extensions.getByType<PublishingExtension>().publications)
            }
        }
    }
}
