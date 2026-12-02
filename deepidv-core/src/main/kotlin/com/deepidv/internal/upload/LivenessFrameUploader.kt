package com.deepidv.internal.upload

import com.deepidv.LivenessUploadUrls
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch

/**
 * PUTs a custom-liveness capture to the presigned URLs from an `upload-url` call.
 *
 * Frames and the timeline are required, since the attempt is scored from them,
 * so they run in parallel and the first failure fails the upload. They go through
 * [PresignedPutClient], so they get the SDK's upload timeout, 5xx retry and
 * `upload_url_expired` mapping. iOS uses a bare `URLSession` here; the behaviour
 * the caller sees is the same.
 *
 * The replay clip is best-effort. It is launched on [clipScope], which outlives
 * the caller, only after the required PUTs succeed, so it never delays the
 * result, never fails the attempt, and is not cancelled when the caller is.
 */
internal class LivenessFrameUploader(
    private val putClient: PresignedPutClient,
    private val clipScope: CoroutineScope,
) {

    suspend fun upload(
        frames: List<ByteArray>,
        timeline: ByteArray,
        clip: ByteArray?,
        urls: LivenessUploadUrls,
    ) {
        coroutineScope {
            // Frames beyond the number of signed URLs have nowhere to go.
            val framePuts = frames.zip(urls.frameUploadUrls).map { (frame, url) ->
                async { putClient.put(url, frame, "image/jpeg") }
            }
            val timelinePut = async {
                putClient.put(urls.timelineUploadUrl, timeline, "application/json")
            }
            (framePuts + timelinePut).awaitAll()
        }

        val clipUrl = urls.clipUploadUrl
        if (clip != null && clipUrl != null) {
            clipScope.launch {
                try {
                    putClient.put(clipUrl, clip, "video/mp4")
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Throwable) {
                    // Best-effort: a clip that does not land costs only the replay.
                }
            }
        }
    }
}
