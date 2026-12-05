package com.deepidv.ui.liveness.clip

import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaCodecList
import android.media.MediaFormat
import android.media.MediaMuxer
import com.deepidv.ui.capture.ColorFrame
import com.deepidv.ui.capture.image.Nv21
import java.io.File

/**
 * H.264 in an mp4, through [MediaCodec] and [MediaMuxer]. A thin adapter: the
 * queueing, timing and failure policy live in [LivenessClipRecorder].
 *
 * Frames stay in sensor orientation (one colour format for every consumer);
 * the clip is turned upright by the muxer's orientation hint, which players
 * honour. Input goes through [MediaCodec.getInputImage] with
 * `COLOR_FormatYUV420Flexible`, so the codec's own plane layout is respected
 * on every device.
 *
 * Not thread-safe: the recorder never calls it concurrently.
 */
internal class MediaCodecClipEncoder private constructor(
    private val width: Int,
    private val height: Int,
    private val codec: MediaCodec,
    private val muxer: MediaMuxer,
    private val file: File,
) : ClipEncoder {

    private val info = MediaCodec.BufferInfo()
    private var track = -1
    private var muxerStarted = false
    private var samplesWritten = 0
    private var lastPresentationTimeUs = 0L
    private var released = false

    override fun encode(frame: ColorFrame, presentationTimeUs: Long) {
        check(!released)
        // A camera that changes size mid-clip ends the clip.
        require(frame.width == width && frame.height == height)
        drain(endOfStream = false)
        var index = codec.dequeueInputBuffer(INPUT_TIMEOUT_US)
        var attempts = 1
        while (index < 0 && attempts < INPUT_ATTEMPTS) {
            drain(endOfStream = false)
            index = codec.dequeueInputBuffer(INPUT_TIMEOUT_US)
            attempts++
        }
        // An encoder that is still busy drops this frame rather than the clip.
        if (index < 0) return
        // Read the capacity before taking the image (which invalidates the buffer view), so an
        // encoder with padded strides is told the whole padded frame holds data.
        val inputSize = codec.getInputBuffer(index)?.capacity() ?: Nv21.size(width, height)
        val image = checkNotNull(codec.getInputImage(index))
        val planes = image.planes
        Nv21.writeToYuv420(
            frame.nv21, width, height,
            planes[0].buffer, planes[0].rowStride, planes[0].pixelStride,
            planes[1].buffer, planes[1].rowStride, planes[1].pixelStride,
            planes[2].buffer, planes[2].rowStride, planes[2].pixelStride,
        )
        codec.queueInputBuffer(index, 0, inputSize, presentationTimeUs, 0)
        lastPresentationTimeUs = presentationTimeUs
        drain(endOfStream = false)
    }

    override fun finish(): ByteArray? {
        check(!released)
        try {
            val index = codec.dequeueInputBuffer(EOS_TIMEOUT_US)
            if (index >= 0) {
                codec.queueInputBuffer(
                    index, 0, 0, lastPresentationTimeUs, MediaCodec.BUFFER_FLAG_END_OF_STREAM,
                )
                drain(endOfStream = true)
            }
            if (!muxerStarted || samplesWritten == 0) return null
            muxer.stop()
            muxerStarted = false
            return file.readBytes()
        } finally {
            release()
        }
    }

    override fun release() {
        if (released) return
        released = true
        quietly { codec.stop() }
        quietly { codec.release() }
        // Releasing a started muxer stops it first, which throws when it holds no samples.
        quietly { muxer.release() }
        quietly { file.delete() }
    }

    /**
     * Moves encoded output into the muxer. Without [endOfStream] it takes only
     * what is ready now; with it, it waits up to [DRAIN_DEADLINE_MS] for the
     * end-of-stream buffer.
     */
    private fun drain(endOfStream: Boolean) {
        val deadline = System.nanoTime() + DRAIN_DEADLINE_MS * 1_000_000
        while (true) {
            val timeout = if (endOfStream) DRAIN_TIMEOUT_US else 0L
            val index = codec.dequeueOutputBuffer(info, timeout)
            when {
                index == MediaCodec.INFO_TRY_AGAIN_LATER -> {
                    if (!endOfStream || System.nanoTime() > deadline) return
                }
                index == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                    check(!muxerStarted) // the format may change only once
                    track = muxer.addTrack(codec.outputFormat)
                    muxer.start()
                    muxerStarted = true
                }
                index >= 0 -> {
                    val buffer = codec.getOutputBuffer(index)
                    val isConfig = info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG != 0
                    if (buffer != null && info.size > 0 && !isConfig && muxerStarted) {
                        buffer.position(info.offset)
                        buffer.limit(info.offset + info.size)
                        muxer.writeSampleData(track, buffer, info)
                        samplesWritten++
                    }
                    codec.releaseOutputBuffer(index, false)
                    if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) return
                }
                // INFO_OUTPUT_BUFFERS_CHANGED is obsolete with getOutputBuffer(index).
                else -> if (endOfStream && System.nanoTime() > deadline) return
            }
        }
    }

    companion object Factory : ClipEncoderFactory {
        private const val MIME = MediaFormat.MIMETYPE_VIDEO_AVC
        private const val BIT_RATE = 3_000_000
        private const val FRAME_RATE = 30
        private const val I_FRAME_INTERVAL = 1
        private const val INPUT_TIMEOUT_US = 10_000L
        private const val INPUT_ATTEMPTS = 3
        private const val EOS_TIMEOUT_US = 100_000L
        private const val DRAIN_TIMEOUT_US = 10_000L
        private const val DRAIN_DEADLINE_MS = 2_000L

        override fun create(width: Int, height: Int, rotationDegrees: Int): ClipEncoder? {
            if (width <= 0 || height <= 0 || width % 2 != 0 || height % 2 != 0) return null
            val format = MediaFormat.createVideoFormat(MIME, width, height).apply {
                setInteger(
                    MediaFormat.KEY_COLOR_FORMAT,
                    MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible,
                )
                setInteger(MediaFormat.KEY_BIT_RATE, BIT_RATE)
                setInteger(MediaFormat.KEY_FRAME_RATE, FRAME_RATE)
                setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, I_FRAME_INTERVAL)
            }
            val name = MediaCodecList(MediaCodecList.REGULAR_CODECS).findEncoderForFormat(format)
                ?: return null

            var codec: MediaCodec? = null
            var muxer: MediaMuxer? = null
            var file: File? = null
            return try {
                codec = MediaCodec.createByCodecName(name)
                codec.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
                StaleClips.sweepOnce()
                file = File.createTempFile(StaleClips.PREFIX, StaleClips.SUFFIX)
                muxer = MediaMuxer(file.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
                muxer.setOrientationHint(orientationHint(rotationDegrees))
                codec.start()
                MediaCodecClipEncoder(width, height, codec, muxer, file)
            } catch (e: Exception) {
                quietly { codec?.release() }
                quietly { muxer?.release() }
                quietly { file?.delete() }
                null
            }
        }

        /** The muxer accepts only right angles; anything else plays unrotated. */
        private fun orientationHint(rotationDegrees: Int): Int {
            val normalised = ((rotationDegrees % 360) + 360) % 360
            return if (normalised % 90 == 0) normalised else 0
        }

        private inline fun quietly(block: () -> Unit) {
            try {
                block()
            } catch (_: Exception) {
                // Teardown is best-effort; there is nothing left to recover.
            }
        }
    }
}
