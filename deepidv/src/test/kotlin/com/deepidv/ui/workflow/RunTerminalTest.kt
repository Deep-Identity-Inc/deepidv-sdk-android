package com.deepidv.ui.workflow

import com.deepidv.SessionProgress
import com.deepidv.SessionStatus
import kotlin.test.Test
import kotlin.test.assertTrue

class RunTerminalTest {

    @Test
    fun `a verified or rejected session is terminal`() {
        assertTrue(isRunTerminal(0, SessionStatus.VERIFIED, SessionProgress.STARTED))
        assertTrue(isRunTerminal(0, SessionStatus.REJECTED, SessionProgress.STARTED))
    }
}
