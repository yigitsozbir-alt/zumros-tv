package tv.zumros.app.core.watch

import java.util.Locale

/** The longest message the server takes. */
const val MESSAGE_MAX = 500

private const val SENTENCE_ENDS = ".?!"
private val TURKISH = Locale.forLanguageTag("tr")
private val SPACES = Regex("\\s+")

/** The keys show capitals; a message has one only where a sentence starts. */
fun typedInto(text: String, letter: String): String {
    val before = text.trimEnd()
    val starts = before.isEmpty() || (before.last() in SENTENCE_ENDS && before.length < text.length)
    return text + if (starts) letter else letter.lowercase(TURKISH)
}

/**
 * [said] as the next words of [text]. A speech service writes words and not sentences, so the
 * capital a sentence starts with is given here, as the keys give it. What is longer than a
 * message may be ends after a whole word.
 */
fun spokenInto(text: String, said: String): String {
    val words = said.trim().replace(SPACES, " ")
    if (words.isEmpty()) return text
    val before = text.trimEnd()
    val starts = before.isEmpty() || before.last() in SENTENCE_ENDS
    val next = if (starts) words.replaceFirstChar { it.titlecase(TURKISH) } else words
    val whole = if (before.isEmpty()) next else "$before $next"
    if (whole.length <= MESSAGE_MAX) return whole
    val cut = whole.take(MESSAGE_MAX + 1).lastIndexOf(' ')
    return if (cut > before.length) whole.take(cut) else whole.take(MESSAGE_MAX).dropLastWhile { it.isHighSurrogate() }
}
