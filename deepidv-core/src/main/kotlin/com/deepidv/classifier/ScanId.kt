package com.deepidv.classifier

import com.deepidv.InternalDeepIDVApi
import kotlin.random.Random

/**
 * The tag sent with every frame of one camera run: the session id plus 6 random
 * base36 characters, so a scan's frames can be told apart and found by session.
 * Only letters, digits and hyphens are kept, and it is 8 to 64 characters long.
 */
@InternalDeepIDVApi
object ScanId {
    const val RANDOM_LENGTH = 6
    const val MAX_LENGTH = 64

    private const val BASE36_DIGITS = "0123456789abcdefghijklmnopqrstuvwxyz"

    fun make(sessionId: String, random: String = randomBase36()): String {
        val session = sessionId.filter(::isAllowed).take(MAX_LENGTH - random.length - 1)
        return "${session.ifEmpty { "scan" }}-$random"
    }

    fun randomBase36(count: Int = RANDOM_LENGTH): String =
        String(CharArray(count) { BASE36_DIGITS[Random.Default.nextInt(BASE36_DIGITS.length)] })

    /** Whether a tag is one the classifier keeps. */
    fun isValid(id: String): Boolean = id.length in 8..MAX_LENGTH && id.all(::isAllowed)

    private fun isAllowed(c: Char): Boolean =
        c in 'a'..'z' || c in 'A'..'Z' || c in '0'..'9' || c == '-'
}
