package com.deepidv.ui.liveness

import com.deepidv.ChallengeScript
import com.deepidv.ChallengeType
import com.deepidv.DeepIDVException
import com.deepidv.FileInput
import com.deepidv.ui.capture.CameraFrame
import com.deepidv.ui.capture.face.FaceCameraController
import com.deepidv.ui.capture.image.StillEncoder
import com.deepidv.ui.capture.selfie.FaceFrameEvaluator
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeMark
import kotlin.time.TimeSource
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext

/**
 * One captured frame's metadata, uploaded as `timeline.json` beside the JPEGs.
 *
 * [kind] is `"checkpoint"` or `"color"`; [value] is the checkpoint fraction or
 * the `#RRGGBB` colour.
 */
internal data class TimelineEntry(val index: Int, val atMs: Int, val kind: String, val value: String)

/**
 * A finished capture run: the JPEG frames, their timeline, and the replay clip
 * (mp4), which is null whenever recording produced nothing.
 */
internal class CaptureResult(val frames: List<ByteArray>, val timeline: List<TimelineEntry>, val clip: ByteArray?)

/**
 * The timeline as compact JSON, keys in iOS `JSONEncoder` order
 * (`index, atMs, kind, value`), UTF-8.
 */
internal fun encodeTimeline(entries: List<TimelineEntry>): ByteArray =
    entries.joinToString(separator = ",", prefix = "[", postfix = "]") { e ->
        """{"index":${e.index},"atMs":${e.atMs},"kind":${jsonString(e.kind)},"value":${jsonString(e.value)}}"""
    }.encodeToByteArray()

private fun jsonString(s: String): String = buildString(s.length + 2) {
    append('"')
    for (c in s) {
        when (c) {
            '"' -> append("\\\"")
            '\\' -> append("\\\\")
            '\n' -> append("\\n")
            '\r' -> append("\\r")
            '\t' -> append("\\t")
            '\b' -> append("\\b")
            '\u000C' -> append("\\f")
            else -> if (c < ' ') append("\\u").append(c.code.toString(16).padStart(4, '0')) else append(c)
        }
    }
    append('"')
}

/** What the capture screen draws: the oval, the move prompts, the colour overlay. */
internal data class CaptureRunState(
    val centeringDone: Boolean = false,
    /** The face is too close to start the movement challenge ("Move back"). */
    val tooClose: Boolean = false,
    val progress: Double = 0.0,
    /** The `#RRGGBB` colour to flash full screen, or null for none. */
    val activeColor: String? = null,
)

/**
 * Runs the [LivenessChoreography] against the live front camera, taking stills
 * at the movement checkpoints or 200 ms after each flashed colour, and returns
 * them with their timeline and the replay clip. Ported from iOS
 * `CustomLivenessCaptureController` (`run`, `runMovement`, `runLight`,
 * `captureStillData`).
 *
 * Android differs in three guarded places: exposure and white balance are held,
 * best-effort, for the light challenge only; a movement stream that ends before
 * every checkpoint fires fails with [STREAM_ENDED] instead of returning a partial
 * result; and a run that captured no frames fails with [NO_FRAMES], so an empty
 * upload never reaches the server.
 *
 * The camera is stopped on every exit (success, failure, cancellation). The clip
 * never fails the run. The [evaluator] is borrowed, not owned: whoever built it
 * closes it. Evaluation and encoding run on [analysisContext].
 */
internal class CustomLivenessCaptureController(
    private val camera: FaceCameraController,
    private val evaluator: FaceFrameEvaluator,
    private val encoder: StillEncoder,
    private val script: ChallengeScript,
    private val timeSource: TimeSource = TimeSource.Monotonic,
    private val analysisContext: CoroutineContext = EmptyCoroutineContext,
) {

    private val _state = MutableStateFlow(CaptureRunState())
    val state: StateFlow<CaptureRunState> = _state.asStateFlow()

    /**
     * Runs the whole challenge once.
     *
     * @throws DeepIDVException `CAPTURE_FAILED` when the camera will not open,
     *   no face is centred in time, the movement times out, the stream ends
     *   early, or nothing was captured.
     */
    suspend fun run(): CaptureResult {
        val startedAt = timeSource.markNow()
        try {
            camera.start()
        } catch (e: CancellationException) {
            throw e
        } catch (e: DeepIDVException) {
            throw e
        } catch (e: Throwable) {
            throw DeepIDVException.captureFailed("Unable to start the camera.", e)
        }
        try {
            return capture(startedAt)
        } catch (e: CancellationException) {
            throw e
        } catch (e: DeepIDVException) {
            throw e
        } catch (e: Throwable) {
            throw DeepIDVException.captureFailed("Liveness capture failed.", e)
        } finally {
            camera.stop()
        }
    }

    private suspend fun capture(startedAt: TimeMark): CaptureResult {
        val choreo = LivenessChoreography(script)
        val frames = mutableListOf<ByteArray>()
        val timeline = mutableListOf<TimelineEntry>()

        // 1. Centre the face, or give up after the framing timeout.
        camera.frames.firstOrNull { frame ->
            if (startedAt.elapsedNow() > FRAMING_TIMEOUT) throw DeepIDVException.captureFailed(NO_FACE)
            val tick = choreo.ingest(withContext(analysisContext) { evaluator.quality(frame) })
            _state.update { it.copy(centeringDone = tick.centeringDone, tooClose = tick.tooClose) }
            tick.centeringDone
        } ?: throw DeepIDVException.captureFailed(NO_FACE)

        // The clip covers the scan from here, not the framing before it.
        camera.startRecording()

        // 2. The challenge itself.
        when (script.challengeType) {
            ChallengeType.FACE_MOVEMENT -> runMovement(choreo, frames, timeline, startedAt)
            ChallengeType.FACE_MOVEMENT_AND_LIGHT -> runLight(frames, timeline, startedAt)
        }

        if (frames.isEmpty()) throw DeepIDVException.captureFailed(NO_FRAMES)

        // Finalised before the finally's stop() discards the recording.
        return CaptureResult(frames, timeline, stopRecordingSafely())
    }

    private suspend fun runMovement(
        choreo: LivenessChoreography,
        frames: MutableList<ByteArray>,
        timeline: MutableList<TimelineEntry>,
        startedAt: TimeMark,
    ) {
        val phaseStart = timeSource.markNow()
        camera.frames.firstOrNull { frame ->
            if (phaseStart.elapsedNow() > MOVEMENT_TIMEOUT) throw DeepIDVException.captureFailed(TIMED_OUT)
            val tick = choreo.ingest(withContext(analysisContext) { evaluator.quality(frame) })
            _state.update { it.copy(progress = tick.progress) }
            for (cp in tick.checkpointsToCapture) {
                val data = captureStill(fallback = frame) ?: continue
                timeline += TimelineEntry(frames.size, msSince(startedAt), "checkpoint", cp.toString())
                frames += data
            }
            choreo.movementComplete
        } ?: throw DeepIDVException.captureFailed(STREAM_ENDED)
    }

    private suspend fun runLight(
        frames: MutableList<ByteArray>,
        timeline: MutableList<TimelineEntry>,
        startedAt: TimeMark,
    ) {
        val phaseStart = timeSource.markNow()
        val colours = script.steps.filter { it.kind == "color" && it.color != null }
        setExposureLockSafely(true)
        try {
            colours.forEachIndexed { index, step ->
                val colour = step.color ?: return@forEachIndexed
                // Wait for this colour's scheduled offset, then show it.
                val wait = step.atMs.milliseconds - phaseStart.elapsedNow()
                if (wait.isPositive()) delay(wait)
                _state.update { it.copy(activeColor = colour) }
                delay(LIGHT_CAPTURE_LAG)
                captureStill(fallback = null)?.let { data ->
                    timeline += TimelineEntry(frames.size, msSince(startedAt), "color", colour)
                    frames += data
                }
                _state.update { it.copy(progress = (index + 1).toDouble() / colours.size) }
            }
            _state.update { it.copy(activeColor = null) }
        } finally {
            setExposureLockSafely(false)
        }
    }

    /**
     * A dedicated still, else [fallback], JPEG-encoded; null when there is
     * neither or the encoder fails, which drops the frame.
     */
    private suspend fun captureStill(fallback: CameraFrame?): ByteArray? {
        val still = try {
            camera.captureStill()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            fallback
        } ?: return null
        val file = try {
            withContext(analysisContext) { encoder.encode(still) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            return null
        }
        return (file as? FileInput.Bytes)?.bytes
    }

    /** Best-effort: a camera that cannot hold exposure still runs the check. */
    private fun setExposureLockSafely(locked: Boolean) {
        try {
            camera.setExposureAndWhiteBalanceLocked(locked)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Throwable) {
            // The flashes are simply exposure-corrected; nothing else changes.
        }
    }

    /** The clip is extra evidence: a failed finalise never fails the run. */
    private suspend fun stopRecordingSafely(): ByteArray? = try {
        camera.stopRecording()
    } catch (e: CancellationException) {
        throw e
    } catch (_: Throwable) {
        null
    }

    private fun msSince(mark: TimeMark): Int = mark.elapsedNow().inWholeMilliseconds.toInt()

    companion object {
        val FRAMING_TIMEOUT = 20.seconds
        val MOVEMENT_TIMEOUT = 10.seconds
        val LIGHT_CAPTURE_LAG = 200.milliseconds

        const val NO_FACE = "We couldn't detect your face. Please try again."
        const val TIMED_OUT = "Liveness check timed out. Please try again."

        /** Android only: the movement stream ended before every checkpoint fired. */
        const val STREAM_ENDED = "The camera stopped before the check finished."

        /** Android only: every still failed, so there is nothing to upload. */
        const val NO_FRAMES = "No frames were captured. Please try again."
    }
}
