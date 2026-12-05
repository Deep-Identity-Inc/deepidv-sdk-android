package com.deepidv.ui.liveness.clip

import com.deepidv.ui.capture.ColorFrame

/** A scripted [ClipEncoder] that records what it was fed. */
internal class FakeClipEncoder(
    /** Zero-based encode call that throws, or null to never fail. */
    private val failOnEncodeAt: Int? = null,
    private val result: ByteArray? = byteArrayOf(0, 0, 0, 24),
) : ClipEncoder {

    /** `(frameTimestampNanos, presentationTimeUs)` for every frame encoded, in order. */
    val encoded = mutableListOf<Pair<Long, Long>>()
    var released = false
        private set
    var finishCount = 0
        private set

    /** Runs inside [finish], before it returns, to script something arriving mid-finish. */
    var onFinish: (() -> Unit)? = null
    private var encodeCalls = 0

    override fun encode(frame: ColorFrame, presentationTimeUs: Long) {
        check(!released) { "encode after release" }
        val call = encodeCalls++
        if (call == failOnEncodeAt) throw IllegalStateException("scripted encode failure")
        encoded += frame.timestampNanos to presentationTimeUs
    }

    override fun finish(): ByteArray? {
        check(!released) { "finish after release" }
        finishCount++
        onFinish?.invoke()
        return result
    }

    override fun release() {
        released = true
    }
}

/** Records every [create] call and hands back [encoder] (or nothing, or a throw). */
internal class FakeClipEncoderFactory(
    val encoder: FakeClipEncoder? = FakeClipEncoder(),
    private val throwOnCreate: Boolean = false,
) : ClipEncoderFactory {

    /** `(width, height, rotationDegrees)` for every create call. */
    val creates = mutableListOf<Triple<Int, Int, Int>>()

    override fun create(width: Int, height: Int, rotationDegrees: Int): ClipEncoder? {
        creates += Triple(width, height, rotationDegrees)
        if (throwOnCreate) throw IllegalStateException("scripted factory failure")
        return encoder
    }
}
