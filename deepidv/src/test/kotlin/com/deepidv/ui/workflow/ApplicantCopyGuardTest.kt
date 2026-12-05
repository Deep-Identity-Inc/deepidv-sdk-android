package com.deepidv.ui.workflow

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * The workflow and guided-flow screens draw applicant text only from resources: never an exception
 * or server message, never an English literal. Comment and KDoc lines are skipped, as in
 * `UiEnglishLiteralsTest`.
 */
class ApplicantCopyGuardTest {

    private val main = File("src/main/kotlin")
    private val ui = "com/deepidv/ui"
    private val screens = listOf(
        "$ui/workflow/DeepIDVWorkflowScreen.kt",
        "$ui/workflow/steps/IdVerificationStepFlow.kt",
        "$ui/workflow/steps/SubmittingStep.kt",
        "$ui/flow/DeepIDVVerificationFlow.kt",
        "$ui/reverify/ReVerifyScreen.kt",
        "$ui/reverify/ReVerifyPresentation.kt",
        "$ui/reverify/ReVerifyCopy.kt",
        "$ui/igaming/AntiCheatCheckScreen.kt",
        "$ui/igaming/AntiCheatPresentation.kt",
    ).map { File(main, it) }

    private fun codeLines(file: File): List<String> = file.readLines().filterNot {
        val t = it.trimStart()
        t.startsWith("//") || t.startsWith("/*") || t.startsWith("*")
    }

    @Test
    fun `screens never show server or developer text`() {
        screens.forEach { file ->
            assertTrue(file.isFile, "${file.path} is missing")
            // `ReVerifyCopy.message(error)` is the applicant copy, not the exception's text.
            val hits = codeLines(file).filter { Regex("""(?<!ReVerifyCopy)\.message\b""").containsMatchIn(it) }
            assertTrue(hits.isEmpty(), "${file.name} reads .message: $hits")
        }
    }

    @Test
    fun `screens hold no English literals`() {
        val english = Regex(""""[A-Z][a-z]+ [^"]*"""")
        // Developer messages inside DeepIDVException, never drawn.
        val allowed = setOf("\"Workflow step state is unavailable.\"", "\"Selfie capture failed unexpectedly.\"")
        screens.forEach { file ->
            val hits = codeLines(file).flatMap { english.findAll(it).map { m -> m.value }.toList() }
                .filter { it !in allowed }
            assertTrue(hits.isEmpty(), "${file.name} holds English literals: $hits")
        }
    }

    @Test
    fun `the old fixed copy is gone`() {
        val old = listOf(
            "Preparing your verification…", "Syncing…", "Finishing up…", "Select your",
            "Checking your documents…", "Preparing your documents…", "We couldn't verify your documents",
            "Select your verification method", "Verifying your identity…",
        )
        main.walkTopDown().filter { it.isFile && it.extension == "kt" }.forEach { file ->
            val text = file.readText()
            old.forEach { assertFalse(it in text, "\"$it\" is still in ${file.path}") }
        }
        assertFalse(File(main, "$ui/workflow/WorkflowCopy.kt").exists())
        assertEquals(0, main.walkTopDown().count { it.name == "WorkflowCopy.kt" })
    }
}
