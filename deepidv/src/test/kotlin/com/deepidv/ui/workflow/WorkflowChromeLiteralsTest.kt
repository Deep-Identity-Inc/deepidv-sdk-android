package com.deepidv.ui.workflow

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals

class WorkflowChromeLiteralsTest {

    private val english = Regex("\"[A-Z][a-z]+[^\"]*\"")

    /** Phase 5 replaces the capture overlay's label; until then it is the one allowed literal. */
    private val allowed = setOf("\"\$label captured\"")

    private fun literalsIn(path: String): List<String> =
        File(path).readLines()
            .map { it.trim() }
            .filterNot { it.startsWith("//") || it.startsWith("*") || it.startsWith("/*") }
            .flatMap { line -> english.findAll(line).map { it.value }.toList() }
            .filterNot { it in allowed }

    @Test
    fun `shared chrome holds no English literals`() {
        val found = listOf(
            "src/main/kotlin/com/deepidv/ui/workflow/WorkflowChrome.kt",
            "src/main/kotlin/com/deepidv/ui/capture/CaptureChrome.kt",
        ).flatMap { path -> literalsIn(path).map { "$path: $it" } }
        assertEquals(emptyList(), found)
    }
}
