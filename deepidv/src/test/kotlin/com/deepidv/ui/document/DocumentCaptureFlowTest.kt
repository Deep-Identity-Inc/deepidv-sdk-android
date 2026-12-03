package com.deepidv.ui.document

import com.deepidv.DocumentCamera
import com.deepidv.DocumentType
import com.deepidv.ui.capture.document.classifier.ClassifierVerdict
import com.deepidv.ui.capture.document.classifier.FakeClassifier
import com.deepidv.ui.workflow.steps.DocumentCaptureRequest
import kotlin.coroutines.cancellation.CancellationException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest

class DocumentCaptureFlowTest {

    @Test
    fun `a request without a classifier runs on-device only`() {
        val args = documentFlowArguments(DocumentCaptureRequest(DocumentType.PASSPORT, null, DocumentCamera.BACK, true))

        assertEquals(DocumentFlowArguments(DocumentCamera.BACK, true, null), args)
    }

    @Test
    fun `a request with a classifier passes it and its rules through`() = runTest {
        val classifier = FakeClassifier(ClassifierVerdict.Go)
        val request = DocumentCaptureRequest(
            documentType = DocumentType.ID_CARD,
            captureMode = null,
            camera = DocumentCamera.FRONT,
            showsIntro = false,
            classifier = { classifier },
            usesClassifierRules = true,
        )

        val hookup = assertNotNull(documentFlowArguments(request).classifier)

        assertTrue(hookup.usesClassifierRules)
        assertSame(classifier, hookup.makeClassifier(this))
    }

    @Test
    fun `a classifier that cannot be built leaves the capture on-device`() = runTest {
        // A blank session id fails the detect client's constructor; the scan
        // must carry on without the classifier rather than crash the host.
        val hookup = CaptureClassifierHookup(
            makeClassifier = { throw IllegalArgumentException("sessionId must not be blank") },
            usesClassifierRules = true,
        )

        assertNull(buildClassifier(hookup, this))
    }

    @Test
    fun `building a classifier does not swallow cancellation`() = runTest {
        val hookup = CaptureClassifierHookup(
            makeClassifier = { throw CancellationException("gone") },
            usesClassifierRules = false,
        )

        assertFailsWith<CancellationException> { buildClassifier(hookup, this) }
    }

    @Test
    fun `no hookup builds no classifier`() = runTest {
        assertNull(buildClassifier(null, this))
    }
}
