package com.deepidv.ui.workflow.steps

import com.deepidv.DocumentType
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class WorkflowDocumentTypeOptionTest {

    @Test
    fun `each family is recognised by every spelling the catalogue uses`() {
        val options = WorkflowDocumentTypeOption.options(
            listOf("passport", "driving-license", "identification-card"),
        )

        assertEquals(
            listOf(DocumentType.PASSPORT, DocumentType.DRIVERS_LICENSE, DocumentType.ID_CARD),
            options.map { it.documentType },
        )
    }

    @Test
    fun `an exact match is submitted with the server's own spelling`() {
        val options = WorkflowDocumentTypeOption.options(listOf("driver-license", "national-id"))

        assertEquals(listOf("driver-license", "national-id"), options.map { it.wireValue })
    }

    @Test
    fun `case, padding and underscores are all noise`() {
        val options = WorkflowDocumentTypeOption.options(
            listOf("  PASSPORT  ", "Drivers_License", "ID_CARD"),
        )

        assertEquals(
            listOf(DocumentType.PASSPORT, DocumentType.DRIVERS_LICENSE, DocumentType.ID_CARD),
            options.map { it.documentType },
        )
        // The original is still what goes back, however it was written.
        assertEquals(listOf("  PASSPORT  ", "Drivers_License", "ID_CARD"), options.map { it.wireValue })
    }

    @Test
    fun `a region-suffixed passport or licence is captured as its family`() {
        val options = WorkflowDocumentTypeOption.options(listOf("passport-us", "driver-license-eu"))

        assertEquals(
            listOf(DocumentType.PASSPORT, DocumentType.DRIVERS_LICENSE),
            options.map { it.documentType },
        )
        // Submitted as the family's own value: the region is not ours to keep.
        assertEquals(listOf("passport", "drivers-license"), options.map { it.wireValue })
    }

    @Test
    fun `a region-suffixed id card is dropped rather than guessed at`() {
        val options = WorkflowDocumentTypeOption.options(listOf("id-card-us", "national-id-ca"))

        assertTrue(options.isEmpty(), options.toString())
    }

    @Test
    fun `families with no capture ui behind them are dropped`() {
        val options = WorkflowDocumentTypeOption.options(
            listOf("pr-card", "firearm-license", "residence-permit", "passport"),
        )

        assertEquals(listOf(DocumentType.PASSPORT), options.map { it.documentType })
    }

    @Test
    fun `a suffix that is not two letters is not a region`() {
        val options = WorkflowDocumentTypeOption.options(
            listOf("passport-usa", "passport-1", "passport-u"),
        )

        assertTrue(options.isEmpty(), options.toString())
    }

    @Test
    fun `two values that land on the same document keep only the first`() {
        val options = WorkflowDocumentTypeOption.options(
            listOf("drivers-license", "driver-license", "driving-license"),
        )

        assertEquals(1, options.size)
        assertEquals("drivers-license", options.single().wireValue)
    }

    @Test
    fun `the workflow's own ordering survives`() {
        val options = WorkflowDocumentTypeOption.options(listOf("id-card", "passport"))

        assertEquals(listOf(DocumentType.ID_CARD, DocumentType.PASSPORT), options.map { it.documentType })
    }

    @Test
    fun `auto is never offered, whatever the catalogue calls it`() {
        val options = WorkflowDocumentTypeOption.options(listOf("auto", "any", "unknown"))

        assertTrue(options.none { it.documentType == DocumentType.AUTO })
        assertTrue(options.isEmpty())
    }

    @Test
    fun `an empty catalogue produces nothing to pick from`() {
        assertTrue(WorkflowDocumentTypeOption.options(emptyList()).isEmpty())
    }

    @Test
    fun `normalising folds case, padding and underscores together`() {
        assertEquals("drivers-license", WorkflowDocumentTypeOption.normalized(" Drivers_License "))
        assertEquals("passport", WorkflowDocumentTypeOption.normalized("PASSPORT"))
    }
}
