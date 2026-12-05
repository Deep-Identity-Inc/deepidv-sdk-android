package com.deepidv.ui

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Guards every file under `com.deepidv.ui` against hard-coded English: every user-facing string comes from
 * `R.string`, so it is translated and the host's language reaches it.
 *
 * The screens still on their pre-port copy are allow-listed per file with the
 * exact number of English literals they hold today. The test fails when a file
 * not on the list gains one, or a listed file's count changes either way: a new
 * literal fails it, and a removed one means the list must shrink with it.
 */
class UiEnglishLiteralsTest {

    /**
     * Legacy literals, file → count, each with the phase that removes it.
     * Shrink this as phases land; never grow it.
     */
    private val allowList: Map<String, Int> = mapOf(
        // Phases 4/5 (capture stack): exception messages, not drawn on screen.
        "capture/FakeCameraController.kt" to 1,
        "capture/camerax/FaceCameraXController.kt" to 3,
        "capture/face/FakeFaceCameraController.kt" to 2,
        "capture/image/ImageProcessor.kt" to 10,
        "capture/image/JpegStillEncoder.kt" to 1,
        "liveness/CustomLivenessCaptureController.kt" to 6, // iOS-verbatim run-loop failures plus 2 Android-only guards

        // Permanent: developer messages inside DeepIDVException, never rendered (iOS verbatim where iOS has them).
        "capture/document/DocumentCaptureModel.kt" to 6, // iOS-verbatim cancel, failure and camera-refused messages
        "capture/selfie/SelfieCaptureModel.kt" to 5, // iOS-verbatim cancel, failure and camera-refused messages
        "flow/VerificationFlowModel.kt" to 6, // cancel, failure and anti-cheat messages
        "igaming/AntiCheatModel.kt" to 2, // cancel and unexpected-failure messages
        "igaming/AntiCheatPresentation.kt" to 1, // unexpected selfie-failure message
        "liveness/CustomFaceLivenessModel.kt" to 3, // cancel, failure and camera-refused messages
        "reverify/ReVerifyFlowModel.kt" to 6, // iOS-verbatim blank-email, cancel, camera-refused, verified-without-ids, no-id and unexpected-failure messages
        "workflow/DeepIDVWorkflowScreen.kt" to 1, // step-state-unavailable message
        "workflow/WorkflowFlowModel.kt" to 6, // cancel and failure messages
        "workflow/WorkflowStepUiRegistry.kt" to 1, // unsupported-step message
        "workflow/steps/IdVerificationStepModel.kt" to 5, // cancel and failure messages
        "workflow/steps/CustomFaceLivenessStepModel.kt" to 3, // iOS-verbatim cancel, failure and missing-step messages
        "capture/image/DocumentStillEncoder.kt" to 2, // iOS-verbatim no-image-data and encode-failure messages
        "document/DocumentCaptureFlow.kt" to 2, // iOS-verbatim cancel message and the classifier-unavailable Logcat line
        "capture/camerax/CameraXController.kt" to 6, // start/open/capture failure messages and two Logcat lines

        // Permanent: not user-facing.
        "document/DocumentNames.kt" to 94, // English class names that key the generated string resources
        "components/icons/DeepIDVIcons.kt" to 12, // one-word ImageVector debug names
        "capture/document/classifier/DocumentClassifierScanner.kt" to 7, // iOS-verbatim Logcat lines (fallback, upside down), the work-failure fallback line and two debug-only answer-log suffixes
        "capture/document/classifier/DetectDiagnostics.kt" to 1, // debug-only Logcat: classifier answer line
        "capture/document/CaptureDiagnostics.kt" to 3, // debug-only Logcat: per-frame gate-state line
        "capture/document/DetectorDiagnostics.kt" to 5, // debug-only Logcat: why the card detector found nothing
        "workflow/steps/IdStepClassifier.kt" to 2, // Logcat lines: classifier off (detect client refused) or not built
        "localization/LocalizedDeepIDVContent.kt" to 3, // stripped-locale sentinel (T3) and the log message
    )

    private val root = File("src/main/kotlin/com/deepidv/ui")

    @Test
    fun `no English literals outside the allow-list`() {
        val found = root.walkTopDown()
            .filter { it.isFile && it.extension == "kt" }
            .associate { it.relativeTo(root).invariantSeparatorsPath to englishLiterals(it.readText()) }
            .filterValues { it.isNotEmpty() }

        val counts = found.mapValues { it.value.size }
        val detail = (counts.keys + allowList.keys).sorted()
            .filter { counts[it] != allowList[it] }
            .joinToString("\n") { "$it: allowed ${allowList[it] ?: 0}, found ${found[it].orEmpty()}" }
        assertEquals(allowList.toSortedMap(), counts.toSortedMap(), detail)
    }

    @Test
    fun `the scanner sees plain and interpolated English and skips comments`() {
        val source = """
            // "Not this"
            /* "Nor this" */
            val a = "Hold steady"
            val b = "${'$'}label captured"
            val c = "${'$'}{side.name} side"
            val d = "id_card"
            val e = 'x'
            val f = "${'$'}{if (x) "no" else "yes"} more words"
        """.trimIndent()

        assertEquals(
            listOf("Hold steady", "\$ captured", "\$ side", "\$ more words"),
            englishLiterals(source),
        )
        assertTrue(englishLiterals("val tag = \"en\"").isEmpty())
        assertTrue(englishLiterals("@SuppressLint(\"AppBundleLocaleChanges\")").isEmpty())
    }

    /** The English string literals in [source], with each template replaced by `$`. */
    private fun englishLiterals(source: String): List<String> =
        stringLiterals(source).filter(::looksEnglish)

    private fun looksEnglish(literal: String): Boolean {
        // CamelCase identifiers (lint IDs, vector names) are not copy.
        if (Regex("""^[A-Z][a-z]+(?:[A-Z][a-z]*)+$""").matches(literal)) return false
        val text = literal.replace("$", "")
        return Regex("""^\s*[A-Z][a-z]+""").containsMatchIn(text) ||
            Regex("""[A-Za-z]{2,}\s+[A-Za-z]{2,}""").containsMatchIn(text) ||
            ('$' in literal && Regex("""[A-Za-z]{3,}""").containsMatchIn(text))
    }

    /**
     * The string literals in Kotlin [source], comments skipped; each `${...}` or
     * `$name` template becomes `$`. Enough Kotlin for this module's sources.
     */
    private fun stringLiterals(source: String): List<String> {
        val out = mutableListOf<String>()
        var i = 0
        fun readString(): String {
            val sb = StringBuilder()
            i++ // opening quote
            while (i < source.length && source[i] != '"') {
                val ch = source[i]
                when {
                    ch == '\\' -> { sb.append(source.getOrNull(i + 1) ?: ""); i += 2 }
                    ch == '$' && source.getOrNull(i + 1) == '{' -> {
                        i++ // the '$'; the loop starts on the '{'
                        var depth = 0
                        do {
                            when (source[i]) {
                                '{' -> depth++
                                '}' -> depth--
                                '"' -> { readString(); continue } // nested string in the template
                            }
                            i++
                        } while (depth > 0 && i < source.length)
                        sb.append('$')
                    }
                    ch == '$' && source.getOrNull(i + 1)?.isJavaIdentifierStart() == true -> {
                        i++
                        while (i < source.length && source[i].isJavaIdentifierPart()) i++
                        sb.append('$')
                    }
                    else -> { sb.append(ch); i++ }
                }
            }
            i++ // closing quote
            return sb.toString()
        }
        while (i < source.length) {
            when {
                source.startsWith("//", i) -> i = source.indexOf('\n', i).let { if (it < 0) source.length else it }
                source.startsWith("/*", i) -> i = source.indexOf("*/", i + 2).let { if (it < 0) source.length else it + 2 }
                source[i] == '\'' -> {
                    i++
                    while (i < source.length && source[i] != '\'') i += if (source[i] == '\\') 2 else 1
                    i++
                }
                source[i] == '"' -> out += readString()
                else -> i++
            }
        }
        return out
    }
}
