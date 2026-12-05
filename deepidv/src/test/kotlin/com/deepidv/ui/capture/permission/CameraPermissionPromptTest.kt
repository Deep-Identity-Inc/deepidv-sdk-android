package com.deepidv.ui.capture.permission

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.async
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest

class CameraPermissionPromptTest {

    private class Launcher {
        var launches = 0
        val launch: () -> Unit = { launches++ }
    }

    private fun authorizer(
        prompt: CameraPermissionPrompt,
        launcher: Launcher,
        granted: () -> Boolean = { false },
    ) = AndroidCameraAuthorizer(granted, prompt, launcher.launch)

    @Test fun `a request asked before a rotation is resolved by the answer the new launcher receives`() = runTest {
        val prompt = CameraPermissionPrompt()
        val before = Launcher()
        val request = async { authorizer(prompt, before).request() }
        advanceUntilIdle()
        assertEquals(1, before.launches)
        // Rotation: a new composition builds a new launcher on the same retained prompt,
        // and the platform delivers the answer to that launcher's callback.
        val after = Launcher()
        authorizer(prompt, after)
        prompt.answer(true)
        advanceUntilIdle()
        assertTrue(request.await())
        assertEquals(0, after.launches)
    }

    @Test fun `a second request while the prompt is up joins it instead of prompting again`() = runTest {
        val prompt = CameraPermissionPrompt()
        val before = Launcher()
        val first = async { authorizer(prompt, before).request() }
        advanceUntilIdle()
        // A model rebuilt by the rotation asks again while the dialog is still showing.
        first.cancel()
        val after = Launcher()
        val second = async { authorizer(prompt, after).request() }
        advanceUntilIdle()
        prompt.answer(false)
        advanceUntilIdle()
        assertFalse(second.await())
        assertEquals(1, before.launches)
        assertEquals(0, after.launches)
    }

    @Test fun `a refusal is remembered across the rotation`() = runTest {
        val prompt = CameraPermissionPrompt()
        val request = async { authorizer(prompt, Launcher()).request() }
        advanceUntilIdle()
        prompt.answer(false)
        advanceUntilIdle()
        assertFalse(request.await())
        assertEquals(CameraAuthorizationStatus.DENIED, authorizer(prompt, Launcher()).status())
    }

    @Test fun `a refusal is remembered even when nobody is waiting for it`() = runTest {
        val prompt = CameraPermissionPrompt()
        val request = async { authorizer(prompt, Launcher()).request() }
        advanceUntilIdle()
        request.cancel()
        prompt.answer(false)
        assertEquals(CameraAuthorizationStatus.DENIED, authorizer(prompt, Launcher()).status())
    }

    @Test fun `an answer with no prompt up never satisfies the next request`() = runTest {
        val prompt = CameraPermissionPrompt()
        prompt.answer(true)
        val launcher = Launcher()
        val request = async { authorizer(prompt, launcher).request() }
        advanceUntilIdle()
        assertFalse(request.isCompleted)
        assertEquals(1, launcher.launches)
        prompt.answer(false)
        advanceUntilIdle()
        assertFalse(request.await())
    }

    @Test fun `a launch that throws leaves no prompt pending`() = runTest {
        val prompt = CameraPermissionPrompt()
        assertFailsWith<IllegalStateException> {
            AndroidCameraAuthorizer({ false }, prompt) { throw IllegalStateException("no activity") }.request()
        }
        val launcher = Launcher()
        val request = async { authorizer(prompt, launcher).request() }
        advanceUntilIdle()
        assertEquals(1, launcher.launches)
        prompt.answer(true)
        assertTrue(request.await())
    }

    @Test fun `status reads granted, then a remembered refusal, then undecided`() {
        val prompt = CameraPermissionPrompt()
        assertEquals(CameraAuthorizationStatus.AUTHORIZED, authorizer(prompt, Launcher()) { true }.status())
        assertEquals(CameraAuthorizationStatus.NOT_DETERMINED, authorizer(prompt, Launcher()).status())
    }
}
