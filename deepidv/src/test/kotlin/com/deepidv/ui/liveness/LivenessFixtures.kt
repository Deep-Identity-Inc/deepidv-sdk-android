package com.deepidv.ui.liveness

import com.deepidv.ChallengeScript
import com.deepidv.ChallengeStep
import com.deepidv.ChallengeType
import com.deepidv.ui.capture.selfie.FaceQuality

/** A movement challenge: one "move closer" prompt. */
internal val movementScript = ChallengeScript(
    ChallengeType.FACE_MOVEMENT,
    2000,
    listOf(ChallengeStep("move-closer", 0)),
)

/** A light challenge: four colours, one a second. */
internal val lightScript = ChallengeScript(
    ChallengeType.FACE_MOVEMENT_AND_LIGHT,
    4000,
    listOf("#FF0000", "#00FF00", "#0000FF", "#FFFF00").mapIndexed { i, c -> ChallengeStep("color", i * 1000, c) },
)

/** One frame's reading: [count] faces, the face spanning [width] of the frame, [offset] from centre. */
internal fun face(width: Double, offset: Double = 0.05, count: Int = 1) = FaceQuality(count, width, offset)
