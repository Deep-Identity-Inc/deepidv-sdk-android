package com.deepidv.ui.liveness

import com.deepidv.ui.capture.permission.AndroidCameraAuthorizer
import com.deepidv.ui.capture.permission.CameraAuthorizationStatus
import com.deepidv.ui.capture.permission.CameraPermissionPrompt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.async
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest

class CameraAuthorizerRelayTest {

    @Test fun `a request pending when the target is swapped is resolved by the answer to the new target`() = runTest {
        val prompt = CameraPermissionPrompt()
        var oldLaunches = 0
        var newLaunches = 0
        val relay = CameraAuthorizerRelay()
        relay.target = AndroidCameraAuthorizer({ false }, prompt) { oldLaunches++ }
        val request = async { relay.request() }
        advanceUntilIdle()
        // Rotation: the next composition points the relay at its own authorizer.
        relay.target = AndroidCameraAuthorizer({ false }, prompt) { newLaunches++ }
        prompt.answer(true) // the new launcher's callback
        advanceUntilIdle()
        assertTrue(request.await())
        assertEquals(1, oldLaunches)
        assertEquals(0, newLaunches)
    }

    @Test fun `a request made before any target is set waits for one rather than refusing`() = runTest {
        val prompt = CameraPermissionPrompt()
        val relay = CameraAuthorizerRelay()
        assertEquals(CameraAuthorizationStatus.NOT_DETERMINED, relay.status())
        val request = async { relay.request() }
        advanceUntilIdle()
        assertFalse(request.isCompleted)
        var launches = 0
        relay.target = AndroidCameraAuthorizer({ false }, prompt) { launches++ }
        advanceUntilIdle()
        assertEquals(1, launches)
        prompt.answer(true)
        assertTrue(request.await())
    }
}
