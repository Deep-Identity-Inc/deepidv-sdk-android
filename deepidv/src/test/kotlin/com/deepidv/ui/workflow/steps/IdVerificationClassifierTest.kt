@file:OptIn(InternalDeepIDVApi::class)

package com.deepidv.ui.workflow.steps

import com.deepidv.CaptureMode
import com.deepidv.DeepIDVClient
import com.deepidv.DeepIDVConfig
import com.deepidv.DocumentCamera
import com.deepidv.DocumentType
import com.deepidv.EmptyStepPayload
import com.deepidv.FileInput
import com.deepidv.IdVerificationSubmission
import com.deepidv.InternalDeepIDVApi
import com.deepidv.classifier.ClassifierScanPolicy
import com.deepidv.classifier.CaptureTrigger
import com.deepidv.classifier.DetectAnswer
import com.deepidv.classifier.DetectFailure
import com.deepidv.classifier.DetectResponse
import com.deepidv.classifier.DocumentClassKind
import com.deepidv.classifier.DocumentGroup
import com.deepidv.classifier.DocumentTier
import com.deepidv.classifier.ExtraFrameSlot
import com.deepidv.classifier.TierCaptureClassification
import com.deepidv.classifier.TypeSource
import com.deepidv.classifier.TypeStrength
import com.deepidv.ui.capture.document.classifier.ClassifierAvailability
import com.deepidv.ui.capture.document.classifier.ClassifierVerdict
import com.deepidv.ui.capture.document.classifier.DocumentClassifierScanner
import com.deepidv.ui.capture.document.classifier.FakeClassifier
import com.deepidv.ui.workflow.StepRecorder
import com.deepidv.ui.workflow.envelope
import com.deepidv.ui.workflow.idRequirements
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest

// How the ID step uses the document classifier. iOS `ClassifierWiringTests.swift`,
// the step-side tests ("MARK: - The ID step"); the model-side ones are in
// ClassifierWiringTest.

private fun photo(byte: Byte): FileInput = FileInput.Bytes(byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), byte))

/** iOS `tier()`: a confirmed licence, sent as an automatic capture. */
private fun tier(id: String = "gb_dvla_dl"): TierCaptureClassification = TierCaptureClassification.from(
    ClassifierScanPolicy.Confirmed(
        id = id,
        confidence = 0.9,
        kind = DocumentClassKind.DRIVERS_LICENCE,
        group = DocumentGroup.DRIVERS_LICENCE,
        source = TypeSource.API,
        strength = TypeStrength.STRONG,
        top3 = listOf(DetectAnswer.Candidate(id, 0.9)),
        votes = 3,
        modelVersion = "m-test",
        captureRotation = 0,
    ),
    CaptureTrigger.AUTO,
)

private val unavailable = DetectResponse.Failure(DetectFailure(403, DetectFailure.Reason.Unavailable))

/** iOS `StepSpy`: what the step sent. */
private class StepSpy {
    val submissions = mutableListOf<IdVerificationSubmission>()
    val extraUploads = mutableListOf<Map<ExtraFrameSlot, FileInput>>()
}

/** iOS `available(sendsExtraFrames:)`: a session whose classifier has answered once. */
private fun available(sendsExtraFrames: Boolean = false): ClassifierAvailability =
    ClassifierAvailability(sendsExtraFrames = sendsExtraFrames).apply {
        record(DetectResponse.Answer(DetectAnswer(present = false)))
    }

/** iOS `setup.make`: an off classifier, so only the step's own wiring is under test. */
private fun stepClassifier(availability: ClassifierAvailability): IdStepClassifier =
    IdStepClassifier(availability) { _, _, _ -> FakeClassifier(ClassifierVerdict.Off) }

class IdVerificationClassifierTest {

    /** iOS `makeStep`: the step model, with the classifier's availability as its fields policy. */
    private fun TestScope.makeStep(classifier: IdStepClassifier?, spy: StepSpy): IdVerificationStepModel =
        IdVerificationStepModel(
            scope = this,
            requirements = idRequirements(validIdTypes = listOf("passport", "drivers-license", "national-id")),
            upload = { files -> files.keys.associateWith { "key-${it.name.lowercase()}" } },
            uploadExtraFrames = { files ->
                spy.extraUploads += files
                files.keys.associateWith { "x-${it.wireValue}" }
            },
            submit = { submission ->
                spy.submissions += submission
                envelope(EmptyStepPayload)
            },
            classifierFields = classifier?.availability,
            onCompleted = StepRecorder().onCompleted,
            onFailed = StepRecorder().onFailed,
        )

    /** iOS `completeLicence`: picks a licence, photographs it with [report], then the selfie. */
    private fun TestScope.completeLicence(model: IdVerificationStepModel, report: FrontCaptureReport?) {
        model.start()
        model.selectType(DocumentType.DRIVERS_LICENSE)
        if (report != null) model.frontCaptured(report, DocumentSlot.PRIMARY)
        model.documentCaptured(photo(1), back = photo(2))
        model.selfieCaptured(photo(3))
        advanceUntilIdle()
    }

    private fun capturing(type: DocumentType) =
        IdVerificationStepModel.Phase.CapturingDocument(DocumentSlot.PRIMARY, type, CaptureMode.FRONT_AND_BACK)

    /**
     * The ID step's half of iOS `theRulesFollowTheSessionsClassifier` (the
     * capture model's half is in ClassifierWiringTest): no classifier, no
     * rules; an available one, its rules; off again after a 403.
     */
    @Test
    fun `the rules follow the sessions classifier`() {
        assertFalse(idDocumentCaptureRequest(capturing(DocumentType.ID_CARD), DocumentCamera.BACK, false, null).usesClassifierRules)

        val availability = ClassifierAvailability()
        val classifier = stepClassifier(availability)
        assertTrue(classifier.usesClassifierRules)
        assertTrue(idDocumentCaptureRequest(capturing(DocumentType.ID_CARD), DocumentCamera.BACK, false, classifier).usesClassifierRules)

        availability.record(unavailable)
        assertEquals(ClassifierAvailability.State.UNAVAILABLE, availability.state)
        assertFalse(classifier.usesClassifierRules)
        assertFalse(idDocumentCaptureRequest(capturing(DocumentType.ID_CARD), DocumentCamera.BACK, false, classifier).usesClassifierRules)
    }

    @Test
    fun `the classification is sent once the classifier has answered`() = runTest {
        val spy = StepSpy()
        val model = makeStep(stepClassifier(available()), spy)
        completeLicence(model, FrontCaptureReport(tier(), emptyList()))
        val submission = spy.submissions.first()
        assertEquals("gb_dvla_dl", submission.captureClassification?.tiers?.get(DocumentTier.PRIMARY)?.documentType)
        assertTrue(submission.extraFrameUploads.isEmpty())
    }

    @Test
    fun `no fields are sent while the classifier has never answered`() = runTest {
        for (classifier in listOf(stepClassifier(ClassifierAvailability()), null)) {
            val spy = StepSpy()
            val model = makeStep(classifier, spy)
            completeLicence(model, FrontCaptureReport(tier(), emptyList()))
            val submission = spy.submissions.first()
            assertFalse(submission.hasClassifierFields)
        }
    }

    // iOS `aServerThatRejectsTheFieldsGetsOneSubmissionWithoutThem`: on Android
    // the resubmission without the classifier's fields is core's
    // (`WorkflowService.submitIdVerification`), pinned by WorkflowServiceTest's
    // `a validation rejection of classifier fields resubmits once without them`,
    // not by the step model.

    @Test
    fun `an unconfirmed front sends no tier`() = runTest {
        val spy = StepSpy()
        val model = makeStep(stepClassifier(available()), spy)
        completeLicence(model, FrontCaptureReport(null, emptyList()))
        assertNull(spy.submissions.first().captureClassification)
    }

    @Test
    fun `extra frames are uploaded and sent only when enabled`() = runTest {
        val frames = listOf(photo(7), photo(8))
        val spy = StepSpy()
        val model = makeStep(stepClassifier(available(sendsExtraFrames = true)), spy)
        completeLicence(model, FrontCaptureReport(tier(), frames))
        assertEquals(setOf(ExtraFrameSlot.ID_FRONT_1, ExtraFrameSlot.ID_FRONT_2), spy.extraUploads.first().keys)
        assertEquals(
            mapOf(ExtraFrameSlot.ID_FRONT_1 to "x-id_front_extra_1", ExtraFrameSlot.ID_FRONT_2 to "x-id_front_extra_2"),
            spy.submissions.first().extraFrameUploads,
        )

        val offSpy = StepSpy()
        val off = makeStep(stepClassifier(available()), offSpy)
        completeLicence(off, FrontCaptureReport(tier(), frames))
        assertTrue(offSpy.extraUploads.isEmpty())
        assertTrue(offSpy.submissions.first().extraFrameUploads.isEmpty())
    }

    @Test
    fun `passports get a scanner and an unavailable classifier none`() = runTest {
        val availability = ClassifierAvailability()
        val classifier = stepClassifier(availability)
        assertNotNull(classifier.classifierFor(DocumentType.DRIVERS_LICENSE, this))
        assertNotNull(classifier.classifierFor(DocumentType.PASSPORT, this))
        availability.record(unavailable)
        assertNull(classifier.classifierFor(DocumentType.DRIVERS_LICENSE, this))
        assertFalse(classifier.usesClassifierRules)
        // The step itself now answers none, for a passport too.
        val request = idDocumentCaptureRequest(capturing(DocumentType.PASSPORT), DocumentCamera.BACK, false, classifier)
        assertNull(request.classifier?.invoke(this))
    }

    @Test
    fun `the classifier is on by default and can be turned off`() {
        assertTrue(DeepIDVConfig(apiKey = "sk_test").usesDocumentClassifier)
        assertFalse(DeepIDVConfig(apiKey = "sk_test", usesDocumentClassifier = false).usesDocumentClassifier)
        val off = DeepIDVClient(DeepIDVConfig(apiKey = "sk_test", usesDocumentClassifier = false))
        assertNull(idStepClassifier(off, "s"))
    }

    // Beyond iOS: the production wiring and its failure paths.

    @Test
    fun `the session classifier is the document scanner, sending extra frames`() = runTest {
        val classifier = assertNotNull(idStepClassifier(DeepIDVClient(DeepIDVConfig(apiKey = "sk_test")), "s"))
        assertTrue(classifier.availability.sendsExtraFrames)
        assertEquals(ClassifierAvailability.State.UNKNOWN, classifier.availability.state)
        assertTrue(classifier.usesClassifierRules)
        val scanner = assertIs<DocumentClassifierScanner>(classifier.classifierFor(DocumentType.PASSPORT, this))
        scanner.stop()
    }

    @Test
    fun `a session id the detect client refuses leaves the step on the on-device checks`() {
        assertNull(idStepClassifier(DeepIDVClient(DeepIDVConfig(apiKey = "sk_test")), " "))
    }

    @Test
    fun `a classifier that cannot be built turns its rules off for the rest of the step`() = runTest {
        val availability = available()
        val classifier = IdStepClassifier(availability) { _, _, _ -> throw IllegalStateException("no scanner") }
        assertTrue(classifier.usesClassifierRules)

        assertNull(classifier.classifierFor(DocumentType.ID_CARD, this))
        assertFalse(classifier.usesClassifierRules)
        assertNull(classifier.classifierFor(DocumentType.PASSPORT, this))
        // The server still accepts the fields of the answers it already gave.
        assertTrue(availability.sendsClassifierFields)
    }

    @Test
    fun `the capture request carries the step's classifier and its rules`() = runTest {
        val classifier = stepClassifier(ClassifierAvailability())
        val request = idDocumentCaptureRequest(capturing(DocumentType.PASSPORT), DocumentCamera.FRONT, true, classifier)
        assertEquals(DocumentType.PASSPORT, request.documentType)
        assertEquals(CaptureMode.FRONT_AND_BACK, request.captureMode)
        assertEquals(DocumentCamera.FRONT, request.camera)
        assertTrue(request.showsIntro)
        assertTrue(request.usesClassifierRules)
        assertNotNull(assertNotNull(request.classifier).invoke(this))
    }
}
