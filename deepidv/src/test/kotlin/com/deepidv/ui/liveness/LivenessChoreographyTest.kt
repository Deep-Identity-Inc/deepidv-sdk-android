package com.deepidv.ui.liveness

import com.deepidv.ui.capture.selfie.FaceQuality
import com.deepidv.ui.liveness.LivenessChoreography.Companion.HOLD_CENTERED_FRAMES
import com.deepidv.ui.liveness.LivenessChoreography.Companion.MAX_START_FACE_WIDTH_RATIO
import com.deepidv.ui.liveness.LivenessChoreography.Companion.MOVEMENT_CHECKPOINTS
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class LivenessChoreographyTest {

    // iOS: centeringRequiresCenteredAdequateFaceHeld
    @Test
    fun `centering needs a centred adequate face held`() {
        val choreo = LivenessChoreography(movementScript)
        // Too small: not centred.
        assertFalse(choreo.ingest(face(0.10)).centeringDone)
        // Off-centre: not centred, and the hold resets.
        assertFalse(choreo.ingest(face(0.40, offset = 0.50)).centeringDone)
        // Adequate and centred, held for the required frames.
        var done = false
        repeat(HOLD_CENTERED_FRAMES) { done = choreo.ingest(face(0.40)).centeringDone }
        assertTrue(done)
    }

    // iOS: multipleFacesBlockCentering
    @Test
    fun `multiple faces block centering`() {
        val choreo = LivenessChoreography(movementScript)
        repeat(HOLD_CENTERED_FRAMES) { choreo.ingest(face(0.40, count = 2)) }
        assertFalse(choreo.centeringDone)
    }

    // iOS: movementCheckpointsFireOnceAsProximityGrows
    @Test
    fun `movement checkpoints fire once as the face approaches`() {
        val choreo = LivenessChoreography(movementScript)
        repeat(HOLD_CENTERED_FRAMES) { choreo.ingest(face(0.30)) }
        // Grow from the start (0.30) toward the target (0.55), collecting every fired checkpoint.
        val fires = mutableListOf<Double>()
        var i = 0
        while (true) {
            val ratio = 0.30 + i * 0.02
            if (ratio > 0.56 + 1e-9) break
            fires += choreo.ingest(face(ratio)).checkpointsToCapture
            i++
        }
        assertEquals(MOVEMENT_CHECKPOINTS.toSet(), fires.toSet())
        assertEquals(MOVEMENT_CHECKPOINTS.size, fires.size, "each checkpoint fires exactly once")
        assertTrue(choreo.movementComplete)
    }

    // iOS: movementCenteringWaitsForTheFaceToMoveBack
    @Test
    fun `movement centering waits for the face to move back`() {
        val choreo = LivenessChoreography(movementScript)
        var tick = LivenessChoreography.Tick(centeringDone = false, progress = 0.0, checkpointsToCapture = emptyList())
        repeat(HOLD_CENTERED_FRAMES * 2) { tick = choreo.ingest(face(0.55)) }
        assertFalse(tick.centeringDone)
        assertTrue(tick.tooClose)

        repeat(HOLD_CENTERED_FRAMES) { tick = choreo.ingest(face(MAX_START_FACE_WIDTH_RATIO)) }
        assertTrue(tick.centeringDone)
        assertFalse(tick.tooClose)
    }

    // iOS: movingTooCloseResetsTheCenteringHold
    @Test
    fun `moving too close resets the centering hold`() {
        val choreo = LivenessChoreography(movementScript)
        repeat(HOLD_CENTERED_FRAMES - 1) { choreo.ingest(face(0.35)) }
        choreo.ingest(face(0.50))
        val tick = choreo.ingest(face(0.35))
        assertFalse(tick.centeringDone)
    }

    // iOS: lightChallengeHasNoStartDistanceLimit
    @Test
    fun `the light challenge has no start distance limit`() {
        val choreo = LivenessChoreography(lightScript)
        var tick = LivenessChoreography.Tick(centeringDone = false, progress = 0.0, checkpointsToCapture = emptyList())
        repeat(HOLD_CENTERED_FRAMES) { tick = choreo.ingest(face(0.60)) }
        assertTrue(tick.centeringDone)
        assertFalse(tick.tooClose)
    }

    // iOS: widestAllowedStartStillClearsTheServerGrowthGate
    @Test
    fun `the widest allowed start still clears the server growth gate`() {
        // The server passes a movement capture only when the mean face size of the
        // last two frames is at least 1.15x the first two. From the widest allowed
        // start, a steady approach must clear that with room to spare.
        val choreo = LivenessChoreography(movementScript)
        val start = MAX_START_FACE_WIDTH_RATIO
        repeat(HOLD_CENTERED_FRAMES) { choreo.ingest(face(start)) }

        val capturedWidths = mutableListOf<Double>()
        var ratio = start
        while (!choreo.movementComplete && ratio <= 0.60) {
            val tick = choreo.ingest(face(ratio))
            capturedWidths += tick.checkpointsToCapture.map { ratio }
            ratio += 0.005
        }

        assertEquals(MOVEMENT_CHECKPOINTS.size, capturedWidths.size)
        val first = (capturedWidths[0] + capturedWidths[1]) / 2
        val last = (capturedWidths[2] + capturedWidths[3]) / 2
        assertTrue(last / first >= 1.2, "growth was ${last / first}")
    }

    @Test
    fun `a lost face after centering fires no checkpoint`() {
        val choreo = LivenessChoreography(movementScript)
        repeat(HOLD_CENTERED_FRAMES) { choreo.ingest(face(0.30)) }
        assertEquals(listOf(0.0), choreo.ingest(face(0.30)).checkpointsToCapture)

        repeat(10) {
            val tick = choreo.ingest(FaceQuality(0))
            assertEquals(emptyList(), tick.checkpointsToCapture)
            assertEquals(0.0, tick.progress)
        }
        assertFalse(choreo.movementComplete)
    }
}
