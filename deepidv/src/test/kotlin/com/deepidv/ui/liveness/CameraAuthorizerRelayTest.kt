package com.deepidv.ui.liveness

import com.deepidv.ui.capture.permission.AndroidCameraAuthorizer
import com.deepidv.ui.capture.permission.CameraAuthorizationStatus
import com.deepidv.ui.capture.permission.CameraPermissionPrompt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertSame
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

    @Test fun `release clears only the authorizer that is still the target`() {
        val prompt = CameraPermissionPrompt()
        val relay = CameraAuthorizerRelay()
        val old = AndroidCameraAuthorizer({ true }, prompt) {}
        val new = AndroidCameraAuthorizer({ true }, prompt) {}
        relay.target = old
        relay.target = new

        // The old composition leaves after the new one has bound: the new target stays.
        relay.release(old)
        assertSame(new, relay.target)

        relay.release(new)
        assertNull(relay.target)
        assertEquals(CameraAuthorizationStatus.NOT_DETERMINED, relay.status())
    }

    @Test fun `a request after release waits for the next target instead of using the released one`() = runTest {
        val prompt = CameraPermissionPrompt()
        var releasedLaunches = 0
        val relay = CameraAuthorizerRelay()
        val released = AndroidCameraAuthorizer({ false }, prompt) { releasedLaunches++ }
        relay.target = released
        relay.release(released)

        val request = async { relay.request() }
        advanceUntilIdle()
        assertFalse(request.isCompleted)
        assertEquals(0, releasedLaunches)

        var launches = 0
        relay.target = AndroidCameraAuthorizer({ false }, prompt) { launches++ }
        advanceUntilIdle()
        assertEquals(1, launches)
        prompt.answer(true)
        assertTrue(request.await())
        assertEquals(0, releasedLaunches)
    }
}
