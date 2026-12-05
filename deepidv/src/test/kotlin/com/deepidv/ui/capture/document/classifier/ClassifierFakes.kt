package com.deepidv.ui.capture.document.classifier

import com.deepidv.FileInput
import com.deepidv.classifier.DetectRequest
import com.deepidv.classifier.DetectResponse
import com.deepidv.classifier.TierCaptureClassification
import com.deepidv.ui.capture.CameraFrame
import com.deepidv.ui.capture.ColorFrame
import com.deepidv.ui.capture.document.CaptureQuality
import com.deepidv.ui.capture.document.GuideRect
import com.deepidv.ui.capture.document.NormRect
import com.deepidv.ui.workflow.steps.FrontCaptureReport
import kotlinx.coroutines.delay

/**
 * Answers each request with `answer(request, index)`, recording every request,
 * after [delayMs] of (virtual) time.
 */
internal class ScriptedDetector(
    val delayMs: Long = 0,
    private val answer: (DetectRequest, Int) -> DetectResponse,
) : DetectSending {

    /** Answers the n-th request with the n-th response, and the last one after that. */
    constructor(vararg responses: DetectResponse, delayMs: Long = 0) :
        this(delayMs, { _, index -> responses[minOf(index, responses.size - 1)] })

    private val sent = mutableListOf<DetectRequest>()

    val requests: List<DetectRequest> get() = sent.toList()

    override suspend fun detect(request: DetectRequest): DetectResponse {
        sent.add(request)
        val index = sent.size - 1
        if (delayMs > 0) delay(delayMs)
        return answer(request, index)
    }
}

/**
 * Image work without pixels: frames are told apart by index, which
 * [colourFrame] stores as the colour frame's timestamp.
 */
internal class FakeImaging(
    /** The still's sharpness, unless [sharpnessOf] names the photo. */
    var stillSharpness: Double? = 250.0,
) : ClassifierImaging {

    /** Sharpness by photo bytes, ahead of [stillSharpness]. */
    val sharpnessOf: MutableMap<List<Byte>, Double?> = mutableMapOf()

    /** The size every prepared frame is said to be, the space the classifier's box comes back in; unknown when `null`. */
    var size: Pair<Int, Int>? = null

    override fun imageSize(frame: PreparedFrame): Pair<Int, Int>? = size

    override fun prepare(frame: ColorFrame, box: NormRect?): PreparedFrame =
        PreparedFrame(frame.timestampNanos.toString().toByteArray())

    override fun detectImage(frame: PreparedFrame, rotation: Int): String = "img-${String(frame.jpeg)}-$rotation"

    override fun keptFrame(frame: ColorFrame, window: GuideRect?): FileInput =
        FileInput.Bytes(byteArrayOf(0x4B, (frame.timestampNanos % 256).toByte()))

    /** The box each photo was scored inside, in the order asked; `null` for the usual region. */
    val scoredBoxes: MutableList<NormRect?> = mutableListOf()

    override fun sharpness(photo: FileInput, frameWidth: Int, frameHeight: Int, window: GuideRect?, box: NormRect?): Double? {
        scoredBoxes += box
        val key = (photo as? FileInput.Bytes)?.bytes?.toList()
        return if (key != null && key in sharpnessOf) sharpnessOf[key] else stillSharpness
    }

    override fun turnedOver(photo: FileInput): FileInput? {
        val bytes = (photo as? FileInput.Bytes)?.bytes ?: return null
        return FileInput.Bytes(bytes + 0xEE.toByte())
    }
}

/** A frame with a pre-baked [quality] that carries a 4×4 colour copy, as the document camera attaches. */
internal fun colourFrame(index: Int, quality: CaptureQuality): CameraFrame = CameraFrame(
    index = index,
    syntheticQuality = quality,
    color = ColorFrame(
        width = 4,
        height = 4,
        rotationDegrees = 0,
        nv21 = ByteArray(4 * 4 * 3 / 2),
        timestampNanos = index.toLong(),
    ),
)

/** A classifier with a fixed say, recording what the capture model tells it. */
internal class FakeClassifier(var verdict: ClassifierVerdict) : DocumentClassifying {
    /** Returned in place of the photo, when set. */
    var replacementPhoto: FileInput? = null

    /** Thrown from [frontCaptured], when set, as a classifier with a bug would. */
    var captureError: Throwable? = null
    var classification: TierCaptureClassification? = null
    var shown: ShownDocument? = null

    var observed: Int = 0
        private set

    /** The classifier's card box, as [serverBox] hands it out. */
    var serverBoxReading: ServerBoxReading = ServerBoxReading.UNUSED

    /** How many times the model asked for [serverBox]. */
    var serverBoxAsks: Int = 0
        private set

    /** The reading of every frame observed, in order. */
    val qualities: MutableList<CaptureQuality> = mutableListOf()

    /** `manual` of each capture, in order. */
    val captures: MutableList<Boolean> = mutableListOf()

    /** How many times [stop] was called. */
    var stopCount: Int = 0
        private set

    val stopped: Boolean get() = stopCount > 0

    override val shownDocument: ShownDocument? get() = shown

    override fun observe(frame: CameraFrame, quality: CaptureQuality, framed: Boolean, visionReady: Boolean, now: Double) {
        observed += 1
        qualities += quality
    }

    /** What [backBoxes] hands the card back, when set. */
    var backSource: ServerBoxSource? = null

    /** How many times the model asked for the back's presence calls. */
    var backBoxesAsked: Int = 0
        private set

    override fun backBoxes(): ServerBoxSource? {
        backBoxesAsked += 1
        return backSource
    }

    override fun serverBox(now: Double): ServerBoxReading {
        serverBoxAsks += 1
        return serverBoxReading
    }

    override fun verdict(now: Double): ClassifierVerdict = verdict

    override suspend fun frontCaptured(photo: FileInput, manual: Boolean, now: Double): ClassifiedFront {
        captures.add(manual)
        captureError?.let { throw it }
        return ClassifiedFront(replacementPhoto ?: photo, FrontCaptureReport(classification, emptyList()))
    }

    override fun stop() {
        stopCount += 1
    }
}
