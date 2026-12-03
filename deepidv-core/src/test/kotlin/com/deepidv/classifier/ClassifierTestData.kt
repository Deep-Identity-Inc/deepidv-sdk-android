package com.deepidv.classifier

/** A classifier answer: [id] is the type the classifier names (or `null`), [top3] its ranked guesses. */
fun answer(
    id: String? = null,
    confidence: Double = 0.0,
    top3: List<Pair<String, Double>> = emptyList(),
    present: Boolean = true,
    modelVersion: String? = "m1",
): DetectOutcome.Answer = DetectOutcome.Answer(
    DetectAnswer(
        present = present,
        box = if (present) DetectAnswer.Box(listOf(1.0, 2.0, 3.0, 4.0), score = 0.96) else null,
        documentType = DetectAnswer.DocumentTypeGuess(
            id = id,
            confidence = confidence,
            top3 = top3.map { DetectAnswer.Candidate(it.first, it.second) },
        ),
        modelVersion = modelVersion,
    ),
)

/** A failed call. */
fun failure(status: Int = 500): DetectOutcome.Failure = DetectOutcome.Failure(status)

/**
 * A classifier answer for a card in frame whose best guess is [id] at [confidence].
 * The classifier names the type itself only at 0.502 or more.
 */
fun detectFrame(
    id: String,
    confidence: Double,
    present: Boolean = true,
    second: Pair<String, Double> = "ca_ab_id" to 0.04,
): DetectOutcome.Answer = answer(
    id = if (confidence >= 0.502) id else null,
    confidence = confidence,
    top3 = listOf(id to confidence, second, "us_ga_dl" to 0.03),
    present = present,
)
