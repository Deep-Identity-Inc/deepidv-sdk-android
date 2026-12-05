package com.deepidv.ui.workflow

import com.deepidv.ApiErrorCode
import com.deepidv.DeepIDVException
import com.deepidv.DeepIDVException.Kind
import com.deepidv.WorkflowFailure
import com.deepidv.WorkflowFailure.Code
import com.deepidv.WorkflowFailure.UserAction
import com.deepidv.WorkflowSessionFailure
import com.deepidv.WorkflowStepId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

/** A server string that must never reach the screen. */
private const val SENTINEL = "SERVER_TEXT_DO_NOT_SHOW"
private const val GENERIC_TITLE = "Let's try that again"
private const val GENERIC_BODY = "We couldn't complete this step. Please try again."

private val ID_STEP = WorkflowStepId.ID_VERIFICATION
private val LIVENESS_STEP = WorkflowStepId.FACE_LIVENESS

private fun failure(code: Code, action: UserAction = UserAction.RETRY_STEP) = WorkflowFailure(
    code = code,
    category = WorkflowFailure.Category.OTHER,
    userAction = action,
    isRetryable = true,
    slot = null,
    message = SENTINEL,
)

private val catalogueCodes = listOf(
    Code.ID_FACE_NOT_DETECTED,
    Code.ID_TEXT_NOT_READABLE,
    Code.DOCUMENT_TYPE_NOT_ACCEPTED,
    Code.DOCUMENT_TYPE_UNRECOGNIZED,
    Code.DOCUMENT_TYPE_LOW_CONFIDENCE,
    Code.SELFIE_FACE_NOT_DETECTED,
    Code.SELFIE_MULTIPLE_FACES,
    Code.SELFIE_ID_FACE_MISMATCH,
    Code.LIVENESS_ID_MISMATCH,
    Code.LIVENESS_FAILED,
)

private val allActions = UserAction.entries

private fun FailureCopy.title() = english(title)
private fun FailureCopy.body() = english(body)

private fun copyOf(code: Code, step: WorkflowStepId = ID_STEP, action: UserAction = UserAction.RETRY_STEP) =
    WorkflowFailureCopy.failure(failure(code, action), step)

/** One exception per kind; the `when` has no `else`, so a new kind breaks the build here. */
private fun exceptionFor(kind: Kind): DeepIDVException = when (kind) {
    Kind.VALIDATION -> DeepIDVException.validation(SENTINEL)
    Kind.AUTHENTICATION ->
        DeepIDVException.authentication("$SENTINEL (api key: sk_...abcd)", apiKey = "sk_live_abcd")
    Kind.INSUFFICIENT_FUNDS -> DeepIDVException.insufficientFunds(SENTINEL)
    Kind.AUTHORIZATION -> DeepIDVException.authorization(SENTINEL)
    Kind.NOT_FOUND -> DeepIDVException.notFound(SENTINEL)
    Kind.CONFLICT -> DeepIDVException.conflict(SENTINEL)
    Kind.RATE_LIMIT -> DeepIDVException.rateLimit(SENTINEL)
    Kind.SERVICE_UNAVAILABLE -> DeepIDVException.serviceUnavailable(SENTINEL)
    Kind.API -> DeepIDVException.api(SENTINEL, status = 502)
    Kind.NETWORK -> DeepIDVException.network(SENTINEL)
    Kind.TIMEOUT -> DeepIDVException.timeout(SENTINEL)
    Kind.CAMERA_PERMISSION_DENIED -> DeepIDVException.cameraPermissionDenied(SENTINEL)
    Kind.CANCELLED -> DeepIDVException.cancelled(SENTINEL)
    Kind.CAPTURE_FAILED -> DeepIDVException.captureFailed(SENTINEL)
    Kind.ANTI_CHEAT_BLOCKED -> DeepIDVException.antiCheatBlocked(SENTINEL)
}

/** Every constant on the `ApiErrorCode` companion, found by reflection so new ones are covered. */
private fun allApiCodes(): List<ApiErrorCode> {
    val companion = ApiErrorCode.Companion
    return companion::class.java.methods
        .filter { it.name.startsWith("get") && it.parameterCount == 0 && it.returnType == String::class.java }
        .map { ApiErrorCode(it.invoke(companion) as String) }
}

class WorkflowFailureCopyTest {

    // Step failures

    @Test
    fun `every catalogue code has its own copy`() {
        for (code in catalogueCodes) for (step in listOf(ID_STEP, LIVENESS_STEP)) {
            val copy = copyOf(code, step)
            assertNotEquals(GENERIC_TITLE, copy.title(), "$code")
            assertNotEquals(GENERIC_BODY, copy.body(), "$code")
            assertTrue(copy.title().isNotEmpty())
            assertTrue(copy.body().isNotEmpty())
        }
    }

    @Test
    fun `table rows match their codes`() {
        assertEquals("We couldn't read your ID", copyOf(Code.ID_TEXT_NOT_READABLE).title())

        val notAccepted = copyOf(Code.DOCUMENT_TYPE_NOT_ACCEPTED)
        assertEquals("This document isn't accepted", notAccepted.title())
        assertEquals("Please use a different type of ID.", notAccepted.body())

        assertEquals(
            copyOf(Code.DOCUMENT_TYPE_LOW_CONFIDENCE),
            copyOf(Code.DOCUMENT_TYPE_UNRECOGNIZED),
        )

        assertEquals("We couldn't verify you", copyOf(Code.LIVENESS_FAILED, LIVENESS_STEP).title())
    }

    @Test
    fun `liveness id mismatch reads differently on each step`() {
        val onLiveness = copyOf(Code.LIVENESS_ID_MISMATCH, LIVENESS_STEP)
        val onId = copyOf(Code.LIVENESS_ID_MISMATCH, ID_STEP)
        assertEquals("Your face check doesn't match your ID", onLiveness.title())
        assertEquals("Your ID doesn't match your face check", onId.title())
        assertNotEquals(onLiveness.body(), onId.body())
    }

    @Test
    fun `an unknown code falls back to its user action`() {
        for (action in allActions) {
            val copy = copyOf(Code("SOMETHING_NEW"), action = action)
            assertEquals(GENERIC_TITLE, copy.title())
            assertTrue(copy.body().isNotEmpty())
        }
    }

    @Test
    fun `unknown code action lines are specific`() {
        val unknown = Code("SOMETHING_NEW")
        assertEquals(
            "Please capture your ID again.",
            copyOf(unknown, action = UserAction.RETAKE_DOCUMENT).body(),
        )
        assertEquals(
            "Please take your selfie again.",
            copyOf(unknown, action = UserAction.RETAKE_SELFIE).body(),
        )
        assertEquals(GENERIC_BODY, copyOf(Code.UNKNOWN, action = UserAction.RETRY_STEP).body())
    }

    @Test
    fun `a missing failure uses the generic line`() {
        val copy = WorkflowFailureCopy.failure(null, ID_STEP)
        assertEquals(GENERIC_TITLE, copy.title())
        assertEquals(GENERIC_BODY, copy.body())
    }

    // Run-ending failures

    @Test
    fun `session failure rows`() {
        val exhausted = WorkflowFailureCopy.sessionFailure(
            WorkflowSessionFailure(
                WorkflowSessionFailure.Code.ATTEMPTS_EXHAUSTED,
                ID_STEP,
                failure(Code.ID_TEXT_NOT_READABLE),
            ),
        )
        assertEquals("We couldn't verify your identity", exhausted.title())
        assertEquals("You've used all your attempts.", exhausted.body())

        val expired = WorkflowFailureCopy.sessionFailure(
            WorkflowSessionFailure(WorkflowSessionFailure.Code.SESSION_EXPIRED, null, null),
        )
        assertEquals("This verification has expired", expired.title())
        assertEquals("Please start again.", expired.body())

        val blocked = WorkflowFailureCopy.sessionFailure(
            WorkflowSessionFailure(WorkflowSessionFailure.Code.STEP_BLOCKED, null, null),
        )
        assertTrue(blocked.title().isNotEmpty())
        assertTrue(blocked.body().isNotEmpty())
    }

    // Errors

    @Test
    fun `api code takes precedence over kind`() {
        val terminal = DeepIDVException.conflict(SENTINEL, apiCode = ApiErrorCode.SESSION_TERMINAL)
        assertEquals("This verification is already finished.", WorkflowFailureCopy.error(terminal).body())
        assertNotEquals(
            WorkflowFailureCopy.error(DeepIDVException.conflict(SENTINEL)).body(),
            WorkflowFailureCopy.error(terminal).body(),
        )

        val media = DeepIDVException.validation(SENTINEL, apiCode = ApiErrorCode.INVALID_MEDIA)
        assertEquals(
            "We couldn't use that photo. Please try again.",
            WorkflowFailureCopy.error(media).body(),
        )
        assertEquals(
            "Something went wrong. Please contact support.",
            WorkflowFailureCopy.error(DeepIDVException.validation(SENTINEL)).body(),
        )
    }

    @Test
    fun `an unlisted api code falls back to kind`() {
        val error = DeepIDVException.notFound(SENTINEL, apiCode = ApiErrorCode("SOMETHING_NEW"))
        assertEquals(
            WorkflowFailureCopy.error(DeepIDVException.notFound("x")),
            WorkflowFailureCopy.error(error),
        )
    }

    @Test
    fun `every error kind has copy`() {
        for (kind in Kind.entries) {
            val copy = WorkflowFailureCopy.error(exceptionFor(kind))
            for (line in listOf(copy.title(), copy.body())) {
                assertTrue(line.isNotEmpty(), "$kind")
                assertFalse(line.contains(SENTINEL), "$kind")
                assertFalse(line.contains("sk_"), "$kind")
            }
        }
    }

    // No leak of server text

    @Test
    fun `server text never appears in failure copy`() {
        val codes = catalogueCodes + listOf(Code.UNKNOWN, Code(SENTINEL))
        for (code in codes) for (action in allActions) for (step in listOf(ID_STEP, LIVENESS_STEP)) {
            val copy = copyOf(code, step, action)
            assertFalse(copy.title().contains(SENTINEL))
            assertFalse(copy.body().contains(SENTINEL))
        }
    }

    @Test
    fun `server text never appears in session failure copy`() {
        val codes = listOf(
            WorkflowSessionFailure.Code.ATTEMPTS_EXHAUSTED,
            WorkflowSessionFailure.Code.STEP_BLOCKED,
            WorkflowSessionFailure.Code.SESSION_EXPIRED,
            WorkflowSessionFailure.Code(SENTINEL),
        )
        for (code in codes) {
            val copy = WorkflowFailureCopy.sessionFailure(
                WorkflowSessionFailure(code, ID_STEP, failure(Code.UNKNOWN)),
            )
            assertFalse(copy.title().contains(SENTINEL))
            assertFalse(copy.body().contains(SENTINEL))
        }
    }

    @Test
    fun `server text never appears for any api code`() {
        val known = allApiCodes()
        assertTrue(known.size >= 30, "reflection found only ${known.size} codes")
        for (code in known + ApiErrorCode(SENTINEL)) {
            val copy = WorkflowFailureCopy.error(
                DeepIDVException.api(SENTINEL, status = 418, apiCode = code),
            )
            assertFalse(copy.title().contains(SENTINEL))
            assertFalse(copy.body().contains(SENTINEL))
        }
    }
}
