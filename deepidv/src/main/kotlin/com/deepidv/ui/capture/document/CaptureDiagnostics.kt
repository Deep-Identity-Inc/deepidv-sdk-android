package com.deepidv.ui.capture.document

import com.deepidv.ui.capture.document.DetectorDiagnostics.Companion.f2
import com.deepidv.ui.capture.document.classifier.ClassifierVerdict
import com.deepidv.ui.capture.document.classifier.ServerBoxStatus

/**
 * The document capture's debug log: at most one line every [minInterval]
 * seconds with the whole gate state of a frame — what the detector found (or
 * the best it could not accept, and whether the classifier's box stood in), the measured fill, aspect, glare, sharpness
 * and movement against their limits, the analyzer's verdict, the classifier's
 * and the stage on screen.
 *
 * Plain Kotlin: [isEnabled] and [write] are Logcat's in production
 * (`Log.isLoggable("DeepIDV", DEBUG)`, `adb shell setprop log.tag.DeepIDV DEBUG`).
 * When off, a frame costs one [isEnabled] call: the detector is not asked to
 * describe anything and no string is built. Geometry and scores only, never
 * anything read off the card.
 *
 * Shared by the evaluator (which fills [detector] while [armed]) and the
 * capture model (which [begin]s a frame before measuring it and [reportFrame]s
 * it after deciding). Frames are measured one at a time, so one instance
 * serves the capture.
 */
internal class CaptureDiagnostics(
    private val isEnabled: () -> Boolean,
    private val write: (String) -> Unit,
    private val minInterval: Double = MIN_INTERVAL,
) {
    /** The detector's account of the frame being measured. */
    val detector = DetectorDiagnostics()

    /** Whether the frame being measured is one to report. */
    @Volatile
    var armed: Boolean = false
        private set

    private var lastAt = Double.NEGATIVE_INFINITY

    /**
     * Arms the frame measured next when the log is on and [minInterval] has
     * passed since the last line, on the capture's clock ([now], seconds).
     */
    fun begin(now: Double) {
        armed = false
        if (now - lastAt < minInterval - 1e-9) return
        if (!isEnabled()) return
        lastAt = now
        detector.reset()
        armed = true
    }

    /**
     * Writes the armed frame's line, then disarms. [decision] is the analyzer's
     * gate verdict, [verdict] the classifier's (`null` without one), [guidance]
     * and [stage] what the screen was given. [serverBox] is set when the
     * detector found nothing and the classifier's box was asked for: `det=server`
     * when the frame was measured on it, and why not otherwise.
     */
    fun reportFrame(
        quality: CaptureQuality,
        analyzer: DocumentCaptureAnalyzer,
        tunables: DocumentCaptureTunables,
        checksSharpness: Boolean,
        decision: CaptureDecision,
        verdict: ClassifierVerdict?,
        guidance: CaptureGuidance?,
        stage: CaptureStage,
        holdProgress: Float,
        serverBox: ServerBoxStatus? = null,
    ) {
        if (!armed) return
        armed = false
        write(
            buildString {
                append("doc frame ").append(detector.describe())
                if (serverBox != null) {
                    if (serverBox == ServerBoxStatus.USED) append(" det=server")
                    append(" serverBox=").append(serverBox.diagnosticName)
                }
                append(" | ")
                if (quality.documentDetected) {
                    append("fill=").append(f2(quality.fillRatio)).append('/').append(f2(analyzer.minFill))
                    append(" aspect=").append(f2(quality.aspectRatio))
                    append(if (analyzer.aspectMatches(quality.aspectRatio)) "(ok)" else "(off)")
                    append(" portrait=").append(if (quality.isPortrait) "yes" else "no")
                    append(" glare=").append(f2(quality.glareRatio)).append('/').append(f2(tunables.maxGlareRatio))
                    append(" sharp=").append(quality.sharpness.toInt()).append('/').append(tunables.minSharpness.toInt())
                    if (!checksSharpness) append(NOT_GATED)
                    val shift = analyzer.lastCenterShift
                    append(" move=").append(if (shift.isNaN()) "-" else f2(shift))
                        .append('/').append(f2(tunables.maxCenterJitter))
                    // Steadiness on the classifier's box is its pair check, not this.
                    if (quality.measuredOnServerBox) append(NOT_GATED)
                } else {
                    append("no document")
                }
                append(" | gate=").append(if (decision is CaptureDecision.Guide) decision.hint.toString() else "pass")
                append(" good=").append(analyzer.consecutiveGoodFrames).append('/').append(tunables.stabilityFrameCount)
                append(" | clf=").append(verdict?.toString() ?: "none")
                append(" | hint=").append(guidance?.toString() ?: "none")
                append(" stage=").append(stage.toString())
                append(" hold=").append(f2(holdProgress.toDouble()))
            },
        )
    }

    companion object {
        /** At most four lines a second. */
        const val MIN_INTERVAL: Double = 0.25

        /** Marks a measurement that no gate is applied to on this frame. */
        private const val NOT_GATED = "(not gated)"
    }
}
