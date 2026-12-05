package com.deepidv

/**
 * The liveness challenge a workflow's liveness step asks the device to run.
 *
 * Which one runs is decided by the workflow's server-side configuration, not by
 * the client. Members are added in minor releases, so a `when` over this should
 * carry an `else` branch.
 */
enum class ChallengeType(
    /** The exact string the server sends for this challenge. */
    val wireValue: String,
) {
    /** The applicant moves their face closer to the camera. */
    FACE_MOVEMENT("FaceMovementChallenge"),

    /** The applicant moves closer while the screen flashes a colour sequence. */
    FACE_MOVEMENT_AND_LIGHT("FaceMovementAndLightChallenge"),
}

/** One step of a [ChallengeScript]: a `"move-closer"` prompt or a `"color"` flash. */
data class ChallengeStep(
    /** `"move-closer"` or `"color"`. */
    val kind: String,
    /** Offset from the start of the challenge, in milliseconds. */
    val atMs: Int,
    /** `"#RRGGBB"` for a `"color"` step; `null` otherwise. */
    val color: String? = null,
)

/** The server-authored challenge the device runs while it captures frames. */
data class ChallengeScript(
    /** Which challenge this is. */
    val challengeType: ChallengeType,
    /** How long the challenge lasts, in milliseconds. */
    val durationMs: Int,
    /** The prompts to show, in order. */
    val steps: List<ChallengeStep>,
)

/** A started liveness attempt: the id the server minted for it and the script to run. */
data class CustomLivenessSession(
    /** The server's id for this attempt. A fresh start replaces it. */
    val livenessSessionId: String,
    /** The challenge to run before capturing frames. */
    val script: ChallengeScript,
)

/**
 * Where a liveness attempt's capture goes: one presigned PUT per frame, one for
 * the timeline, and optionally one for a replay clip. The URLs expire after a
 * short while, so they are asked for only once the capture is ready.
 *
 * Not part of the supported surface: only the internal liveness and
 * re-verification services pass it around.
 */
@InternalDeepIDVApi
data class LivenessUploadUrls(
    /** Frame *i* is PUT to the *i*-th URL, as `image/jpeg`. */
    val frameUploadUrls: List<String>,
    /** The object key each frame is filed under, in the same order. */
    val frameKeys: List<String>,
    /** Where the timeline is PUT, as `application/json`. */
    val timelineUploadUrl: String,
    /** The object key the timeline is filed under. */
    val timelineKey: String,
    /** Where the replay clip is PUT. Present only when a clip was asked for and accepted. */
    val clipUploadUrl: String? = null,
    /** The object key the clip is filed under, when there is one. */
    val clipKey: String? = null,
)
