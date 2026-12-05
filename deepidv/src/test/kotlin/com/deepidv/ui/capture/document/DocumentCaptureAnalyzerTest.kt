package com.deepidv.ui.capture.document

import com.deepidv.DocumentType
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

// Ports of DocumentCaptureAnalyzerTests.swift: the gating tests run headless
// with synthetic per-frame metrics fed straight in.
class DocumentCaptureAnalyzerTest {

    /** A frame that passes every gate for the given type — sharp, filled, well-shaped. */
    private fun passingQuality(type: DocumentType = DocumentType.ID_CARD) = CaptureQuality(
        documentDetected = true,
        fillRatio = 0.72,
        aspectRatio = DocumentCaptureAnalyzer.aspectTargets(type).first(),
        sharpness = 300.0,
        glareRatio = 0.0,
    )

    /** A passing frame with the document centred at [center] (for jitter tests). */
    private fun passingQuality(center: Offset) = CaptureQuality(
        documentDetected = true, fillRatio = 0.72, aspectRatio = 1.586,
        sharpness = 300.0, glareRatio = 0.0, center = center,
    )

    private val holdSteady = CaptureDecision.Guide(CaptureGuidance.HoldSteady)

    // MARK: - Per-frame gates (stateless `assess`)

    // iOS: sharpFilledStableFramePassesEveryGate
    @Test
    fun `sharp filled stable frame passes every gate`() {
        val analyzer = DocumentCaptureAnalyzer(DocumentType.ID_CARD)
        assertNull(analyzer.assess(passingQuality()))
    }

    // iOS: noDocumentDetectedAsksToSearch
    @Test
    fun `no document detected asks to search`() {
        val analyzer = DocumentCaptureAnalyzer(DocumentType.ID_CARD)
        assertEquals(CaptureGuidance.Searching, analyzer.assess(CaptureQuality(documentDetected = false)))
    }

    // iOS: documentTooSmallAsksToMoveCloser
    @Test
    fun `document too small asks to move closer`() {
        val analyzer = DocumentCaptureAnalyzer(DocumentType.ID_CARD)
        val quality = passingQuality().copy(fillRatio = 0.40) // below the 0.55 default
        assertEquals(CaptureGuidance.MoveCloser, analyzer.assess(quality))
    }

    // iOS: wrongAspectAsksToFitInFrame
    @Test
    fun `wrong aspect asks to fit in frame`() {
        val analyzer = DocumentCaptureAnalyzer(DocumentType.ID_CARD)
        val quality = passingQuality().copy(aspectRatio = 1.0) // square — far outside the card band
        assertEquals(CaptureGuidance.FitDocumentInFrame, analyzer.assess(quality))
    }

    // iOS: glareAsksToReduceGlare
    @Test
    fun `glare asks to reduce glare`() {
        val analyzer = DocumentCaptureAnalyzer(DocumentType.ID_CARD)
        val quality = passingQuality().copy(glareRatio = 0.20) // above the 0.08 default
        assertEquals(CaptureGuidance.ReduceGlare, analyzer.assess(quality))
    }

    // iOS: blurryFrameAsksToHoldSteady
    @Test
    fun `blurry frame asks to hold steady`() {
        val analyzer = DocumentCaptureAnalyzer(DocumentType.ID_CARD)
        val quality = passingQuality().copy(sharpness = 10.0) // below the 150 default
        assertEquals(CaptureGuidance.HoldSteady, analyzer.assess(quality))
    }

    // iOS: gatesAreCheckedMostFundamentalFirst
    @Test
    fun `gates are checked most fundamental first`() {
        // A frame failing several gates surfaces the earliest one: aspect (shape) is
        // reported before glare or blur, so the hint is the one worth acting on.
        val analyzer = DocumentCaptureAnalyzer(DocumentType.ID_CARD)
        val quality = CaptureQuality(
            documentDetected = true, fillRatio = 0.72, aspectRatio = 1.0,
            sharpness = 5.0, glareRatio = 0.9,
        )
        assertEquals(CaptureGuidance.FitDocumentInFrame, analyzer.assess(quality))
    }

    // MARK: - Per-type aspect band

    // iOS: passportAspectPassesForPassportType
    @Test
    fun `passport aspect passes for passport type`() {
        val analyzer = DocumentCaptureAnalyzer(DocumentType.PASSPORT)
        assertNull(analyzer.assess(passingQuality(DocumentType.PASSPORT)))
    }

    // iOS: aCardHeldSidewaysIsAskedToTurnBeforeMovingCloser
    @Test
    fun `a card held sideways is asked to turn before moving closer`() {
        // Sideways, a card spans less of the frame's width, so it also reads as far away.
        for (type in listOf(DocumentType.ID_CARD, DocumentType.DRIVERS_LICENSE)) {
            val analyzer = DocumentCaptureAnalyzer(type)
            val sideways = passingQuality(type).copy(isPortrait = true, fillRatio = 0.23)
            assertEquals(CaptureGuidance.TurnToLandscape, analyzer.assess(sideways), "$type")
            assertFalse(analyzer.isFramed(sideways), "$type")
        }
    }

    // iOS: aCardInFramesTurnedFromTheScreenIsNeverAskedToTurn
    @Test
    fun `a card in frames turned from the screen is never asked to turn`() {
        // A landscape tablet whose camera still delivers portrait frames: a card
        // held the right way looks tall in the frame.
        val analyzer = DocumentCaptureAnalyzer(DocumentType.DRIVERS_LICENSE)
        analyzer.framesTurnedFromScreen = true
        val card = passingQuality(DocumentType.DRIVERS_LICENSE).copy(isPortrait = true)
        assertNull(analyzer.assess(card))
        assertTrue(analyzer.isFramed(card))
    }

    // iOS: anUprightPassportBookletIsNeverAskedToTurn
    @Test
    fun `an upright passport booklet is never asked to turn`() {
        val analyzer = DocumentCaptureAnalyzer(DocumentType.PASSPORT)
        val booklet = passingQuality(DocumentType.PASSPORT).copy(isPortrait = true)
        assertNull(analyzer.assess(booklet))
        assertTrue(analyzer.isFramed(booklet))
    }

    // iOS: anOpenPassportBookletIsFramedButNotForACard
    @Test
    fun `an open passport booklet is framed but not for a card`() {
        // What Vision measured around an open booklet on an iPad front camera.
        val passport = DocumentCaptureAnalyzer(DocumentType.PASSPORT)
        val card = DocumentCaptureAnalyzer(DocumentType.DRIVERS_LICENSE)
        for (aspect in listOf(1.11, 1.19, 1.24)) {
            val booklet = passingQuality(DocumentType.PASSPORT).copy(aspectRatio = aspect)
            assertNull(passport.assess(booklet), "aspect $aspect")
            assertEquals(CaptureGuidance.FitDocumentInFrame, card.assess(booklet), "aspect $aspect")
        }
    }

    // iOS: autoTypeAcceptsBothPassportAndCardShapes
    @Test
    fun `auto type accepts both passport and card shapes`() {
        val analyzer = DocumentCaptureAnalyzer(DocumentType.AUTO)
        val passportShaped = passingQuality().copy(aspectRatio = 1.42)
        val cardShaped = passingQuality().copy(aspectRatio = 1.586)
        assertNull(analyzer.assess(passportShaped))
        assertNull(analyzer.assess(cardShaped))
    }

    // MARK: - Stability (stateful `evaluate`)

    // iOS: autoCapturesOnlyAfterEnoughConsecutiveGoodFrames
    @Test
    fun `auto captures only after enough consecutive good frames`() {
        val analyzer = DocumentCaptureAnalyzer(
            DocumentType.ID_CARD, DocumentCaptureTunables(stabilityFrameCount = 4),
        )
        val good = passingQuality()

        // The first three good frames are "hold steady"; the fourth trips capture.
        assertEquals(holdSteady, analyzer.evaluate(good))
        assertEquals(holdSteady, analyzer.evaluate(good))
        assertEquals(holdSteady, analyzer.evaluate(good))
        assertEquals(CaptureDecision.Capture, analyzer.evaluate(good))
        assertEquals(4, analyzer.consecutiveGoodFrames)
    }

    // iOS: aFailingFrameResetsTheStabilityStreak
    @Test
    fun `a failing frame resets the stability streak`() {
        val analyzer = DocumentCaptureAnalyzer(
            DocumentType.ID_CARD, DocumentCaptureTunables(stabilityFrameCount = 4),
        )
        val good = passingQuality()
        val blurry = good.copy(sharpness = 10.0)

        analyzer.evaluate(good)
        analyzer.evaluate(good)
        assertEquals(2, analyzer.consecutiveGoodFrames)

        // One bad frame zeroes the streak — a brief good frame mid-wobble can't capture.
        assertEquals(holdSteady, analyzer.evaluate(blurry))
        assertEquals(0, analyzer.consecutiveGoodFrames)

        // It now takes a full fresh run of good frames to lock.
        assertEquals(holdSteady, analyzer.evaluate(good))
        assertEquals(holdSteady, analyzer.evaluate(good))
        assertEquals(holdSteady, analyzer.evaluate(good))
        assertEquals(CaptureDecision.Capture, analyzer.evaluate(good))
    }

    // iOS: resetClearsTheStreakForTheNextSide
    @Test
    fun `reset clears the streak for the next side`() {
        val analyzer = DocumentCaptureAnalyzer(
            DocumentType.ID_CARD, DocumentCaptureTunables(stabilityFrameCount = 3),
        )
        val good = passingQuality()
        analyzer.evaluate(good)
        analyzer.evaluate(good)
        analyzer.reset() // e.g. "Flip your card" between front and back
        assertEquals(0, analyzer.consecutiveGoodFrames)
        assertEquals(holdSteady, analyzer.evaluate(good))
    }

    // MARK: - Inter-frame motion (jitter)

    // iOS: aDriftingDocumentResetsStabilityUntilItHoldsStill
    @Test
    fun `a drifting document resets stability until it holds still`() {
        val analyzer = DocumentCaptureAnalyzer(
            DocumentType.ID_CARD,
            DocumentCaptureTunables(stabilityFrameCount = 3, maxCenterJitter = 0.02),
        )

        // Each frame is sharp/filled/well-shaped, but the centre drifts past the jitter
        // threshold each step (a slow pan while aligning) → the streak never builds.
        analyzer.evaluate(passingQuality(Offset(0.50, 0.5)))
        analyzer.evaluate(passingQuality(Offset(0.56, 0.5)))
        analyzer.evaluate(passingQuality(Offset(0.62, 0.5)))
        assertEquals(0, analyzer.consecutiveGoodFrames)

        // Held still at one spot → the streak accumulates and locks.
        val still = Offset(0.62, 0.5)
        assertEquals(holdSteady, analyzer.evaluate(passingQuality(still)))
        assertEquals(holdSteady, analyzer.evaluate(passingQuality(still)))
        assertEquals(CaptureDecision.Capture, analyzer.evaluate(passingQuality(still)))
    }

    // iOS: smallCenterJitterStillAllowsCapture
    @Test
    fun `small center jitter still allows capture`() {
        // Tiny hand tremor (under the threshold) must not block a steady capture.
        val analyzer = DocumentCaptureAnalyzer(
            DocumentType.ID_CARD,
            DocumentCaptureTunables(stabilityFrameCount = 3, maxCenterJitter = 0.02),
        )
        assertEquals(holdSteady, analyzer.evaluate(passingQuality(Offset(0.500, 0.5))))
        assertEquals(holdSteady, analyzer.evaluate(passingQuality(Offset(0.505, 0.5))))
        assertEquals(CaptureDecision.Capture, analyzer.evaluate(passingQuality(Offset(0.508, 0.5))))
    }

    // MARK: - Framed (what lets a classifier answer vote)

    // iOS: aSoftCardInPositionIsFramedButNotSharpEnoughToCapture
    @Test
    fun `a soft card in position is framed but not sharp enough to capture`() {
        val analyzer = DocumentCaptureAnalyzer(DocumentType.ID_CARD)
        val quality = passingQuality().copy(sharpness = 60.0)
        assertTrue(analyzer.isFramed(quality))
        assertEquals(CaptureGuidance.HoldSteady, analyzer.assess(quality))
    }

    // iOS: aCardOutOfPositionOrUnderGlareIsNotFramed
    @Test
    fun `a card out of position or under glare is not framed`() {
        val analyzer = DocumentCaptureAnalyzer(DocumentType.ID_CARD)
        val far = passingQuality().copy(fillRatio = 0.40)
        val square = passingQuality().copy(aspectRatio = 1.0)
        val glare = passingQuality().copy(glareRatio = 0.2)
        assertTrue(analyzer.isFramed(passingQuality()))
        assertFalse(analyzer.isFramed(CaptureQuality(documentDetected = false)))
        assertFalse(analyzer.isFramed(far))
        assertFalse(analyzer.isFramed(square))
        assertFalse(analyzer.isFramed(glare))
    }

    // iOS: theBlurGateCanBeLeftOut
    @Test
    fun `the blur gate can be left out`() {
        val analyzer = DocumentCaptureAnalyzer(DocumentType.ID_CARD)
        val quality = passingQuality().copy(sharpness = 50.0)
        assertNull(analyzer.assess(quality, checksSharpness = false))
        // Steadiness still counts: a lone frame only starts the streak.
        assertEquals(holdSteady, analyzer.evaluate(quality, checksSharpness = false))
        val glare = quality.copy(glareRatio = 0.2)
        assertEquals(CaptureGuidance.ReduceGlare, analyzer.assess(glare, checksSharpness = false))
    }

    // MARK: - Frames measured on the classifier's box

    private fun onServerBox(center: Offset) = passingQuality(center).copy(measuredOnServerBox = true)

    @Test
    fun `a frame measured on the server box skips the centre jitter check`() {
        val analyzer = DocumentCaptureAnalyzer(DocumentType.ID_CARD)
        analyzer.evaluate(onServerBox(Offset(0.50, 0.50)))
        analyzer.evaluate(onServerBox(Offset(0.55, 0.50)))
        assertEquals(CaptureDecision.Capture, analyzer.evaluate(onServerBox(Offset(0.50, 0.53))))
        assertEquals(3, analyzer.consecutiveGoodFrames)
    }

    @Test
    fun `switching between the detector and the server box does not reset steadiness`() {
        val analyzer = DocumentCaptureAnalyzer(DocumentType.ID_CARD)
        analyzer.evaluate(passingQuality(Offset(0.50, 0.50)))
        analyzer.evaluate(onServerBox(Offset(0.55, 0.50)))
        assertEquals(CaptureDecision.Capture, analyzer.evaluate(passingQuality(Offset(0.50, 0.50))))
        assertEquals(3, analyzer.consecutiveGoodFrames)
    }

    @Test
    fun `detector frames keep the 0_02 jitter check`() {
        val analyzer = DocumentCaptureAnalyzer(DocumentType.ID_CARD)
        analyzer.evaluate(onServerBox(Offset(0.50, 0.50)))
        analyzer.evaluate(passingQuality(Offset(0.50, 0.50)))
        assertEquals(holdSteady, analyzer.evaluate(passingQuality(Offset(0.53, 0.50))))
        assertEquals(0, analyzer.consecutiveGoodFrames)
    }

    @Test
    fun `every other gate still applies to a server box frame`() {
        val analyzer = DocumentCaptureAnalyzer(DocumentType.ID_CARD)
        val small = onServerBox(Offset(0.5, 0.5)).copy(fillRatio = 0.3)
        assertEquals(CaptureDecision.Guide(CaptureGuidance.MoveCloser), analyzer.evaluate(small))
        val glare = onServerBox(Offset(0.5, 0.5)).copy(glareRatio = 0.5)
        assertEquals(CaptureDecision.Guide(CaptureGuidance.ReduceGlare), analyzer.evaluate(glare))
        val blurred = onServerBox(Offset(0.5, 0.5)).copy(sharpness = 10.0)
        assertEquals(holdSteady, analyzer.evaluate(blurred))
        assertEquals(0, analyzer.consecutiveGoodFrames)
    }
}
