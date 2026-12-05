package com.deepidv.ui.capture.document.classifier

import com.deepidv.classifier.ClassifierScanPolicy
import com.deepidv.classifier.DetectFailure
import com.deepidv.classifier.DetectResponse
import com.deepidv.classifier.ScanDecision
import com.deepidv.ui.capture.document.DetectorDiagnostics.Companion.f2
import com.deepidv.ui.capture.document.NormRect

/**
 * What one classifier call sent, for the debug log: the image's size in pixels
 * (the space the answer's box is in; 0 when unknown), turned [rotation]
 * degrees, cut from [crop] of the upright camera frame (normalised, top-left
 * origin; `null` when not known here).
 */
internal class SentImage(val width: Int, val height: Int, val crop: NormRect?, val rotation: Int)

/**
 * The classifier's debug log lines. Class ids, scores and geometry only: the
 * answer carries nothing read off the card, and nothing else is written.
 */
internal object DetectDiagnostics {

    /**
     * `detect #3 rot=0 sent=1280x806 crop[l=0.02 t=0.18 r=0.98 b=0.82] -> present=yes
     * box[x=0.08 y=0.11 w=0.83 h=0.78 score=0.97] class=ca_on_dl conf=0.81
     * top3=[ca_on_dl:0.81 ca_on_id:0.10] model=v3`. The box is the answer's
     * `xyxy` as shares of the sent image: left, top, width, height.
     */
    fun describe(label: String, response: DetectResponse, sent: SentImage?): String = buildString {
        append("detect ").append(label)
        if (sent != null) {
            append(" rot=").append(sent.rotation)
            append(" sent=").append(sent.width).append('x').append(sent.height)
            val crop = sent.crop
            if (crop != null) {
                append(" crop[l=").append(f2(crop.left)).append(" t=").append(f2(crop.top))
                append(" r=").append(f2(crop.right)).append(" b=").append(f2(crop.bottom)).append(']')
            }
        }
        append(" -> ")
        when (response) {
            is DetectResponse.Failure -> {
                append("failure status=").append(response.failure.status)
                append(' ').append(reason(response.failure.reason))
            }
            is DetectResponse.Answer -> {
                val answer = response.answer
                append("present=").append(if (answer.present) "yes" else "no")
                val box = answer.box
                if (box == null) {
                    append(" box=none")
                } else {
                    append(" box[")
                    val xyxy = box.xyxy
                    if (xyxy.size != 4) {
                        append("malformed n=").append(xyxy.size)
                    } else if (sent != null && sent.width > 0 && sent.height > 0) {
                        append("x=").append(f2(xyxy[0] / sent.width))
                        append(" y=").append(f2(xyxy[1] / sent.height))
                        append(" w=").append(f2((xyxy[2] - xyxy[0]) / sent.width))
                        append(" h=").append(f2((xyxy[3] - xyxy[1]) / sent.height))
                    } else {
                        append("px=").append(xyxy.joinToString(",") { it.toInt().toString() })
                    }
                    append(" score=").append(box.score?.let(::f2) ?: "-").append(']')
                }
                val type = answer.documentType
                append(" class=").append(type?.id ?: "-")
                append(" conf=").append(type?.let { f2(it.confidence) } ?: "-")
                append(" top3=[")
                type?.top3?.forEachIndexed { i, candidate ->
                    if (i > 0) append(' ')
                    append(candidate.id).append(':').append(f2(candidate.confidence))
                }
                append(']')
                append(" model=").append(answer.modelVersion ?: "-")
            }
        }
    }

    /**
     * How a normal call's answer was used: the scan rules' reading, what the scan
     * now does, and whether its box can stand in for the on-device detector
     * ([serverBox], judged as it lands: never stale yet; a frame's own line says
     * whether it was still fresh when the frame was measured).
     */
    fun used(
        frameGood: Boolean,
        decision: ScanDecision?,
        step: ClassifierScanPolicy.Step,
        holding: Boolean,
        wrongWayShown: Boolean,
        serverBox: ServerBoxStatus,
    ): String = buildString {
        append("used: frameGood=").append(if (frameGood) "yes" else "no")
        append(" decision=").append(decision?.key?.diagnosticName ?: "-")
        append(" shown=").append(step.shown.name)
        append(" doc=").append(step.state.doc?.id ?: "-")
        append(" hold=").append(if (holding) "yes" else "no")
        step.mismatch?.let { append(" mismatch=").append(it.id) }
        if (wrongWayShown) append(" wrongWay=yes")
        step.fallback?.let { append(" fallback=on-device") }
        append(" serverBox=").append(serverBox.diagnosticName)
    }

    /** How a card back's call was used: for its box alone, never its class. */
    fun presenceOnly(serverBox: ServerBoxStatus): String = buildString {
        append("used:")
        append(" side=back")
        append(" presence-only")
        append(" serverBox=").append(serverBox.diagnosticName)
    }

    private fun reason(reason: DetectFailure.Reason): String = when (reason) {
        DetectFailure.Reason.Unavailable -> "unavailable"
        DetectFailure.Reason.Failed -> "failed"
        is DetectFailure.Reason.RateLimited -> "rate-limited"
    }
}
