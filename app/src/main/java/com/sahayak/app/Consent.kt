package com.sahayak.app

import java.text.Normalizer

/**
 * Did the parent really agree? Everything here leans towards "no": a wrong "no" costs one more question,
 * a wrong "yes" can cost money. Works on Hindi, Punjabi and English, in native script or Roman letters.
 */
fun isYes(answer: String?): Boolean {
    val words = words(answer.orEmpty())
    // "haan na" / "kar do na" is an emphatic yes; any other "na" is a no.
    val said = words.filterIndexed { i, w -> !(w in EMPHATIC_NA && i > 0 && words[i - 1] in BEFORE_EMPHATIC_NA) }
    val phrase = " ${said.joinToString(" ")} "
    if (said.any { it in BLOCKERS } || BLOCKER_PHRASES.any { " $it " in phrase }) return false
    return said.any { it in YES } || YES_PHRASES.any { " $it " in phrase }
}

/**
 * Buttons that can't be undone (pay, send, book, submit) stay locked until the parent says yes to a question
 * about exactly that. One yes opens one button, and only if any amount on it was in the question.
 */
class ConsentGate {
    private var agreedTo: String? = null

    fun onAnswer(question: String, answer: String?) {
        agreedTo = question.takeIf { isYes(answer) && COMMIT_QUESTION.containsMatchIn(normalize(it)) }
    }

    fun revoke() { agreedTo = null }

    /** Null when the button may be pressed, otherwise the reason it is blocked (written for the model). */
    fun check(label: String): String? {
        val text = normalize(label)
        if (!COMMIT_LABEL.containsMatchIn(text) && !ONLY_AMOUNT.matches(text.trim())) return null
        val question = agreedTo ?: return "Blocked: this button sends, pays, books or submits something. First use " +
            "ask_user to read out exactly what will happen, naming the action (send, pay, book, submit), the recipient, " +
            "date or message text, and any amount in digits. Continue only after a yes."
        val unread = amounts(text) - numbers(normalize(question))
        if (unread.isNotEmpty()) {
            revoke()
            return "Blocked: the button says ₹${unread.first()} but that amount was not in your question. " +
                "Use ask_user again with the exact amount in digits."
        }
        revoke()
        return null
    }

    /** Sideways swipes can also commit ("Slide to book ride"). */
    fun checkSwipe(labels: List<String>): String? =
        labels.firstOrNull { SLIDER.containsMatchIn(it) && COMMIT_LABEL.containsMatchIn(normalize(it)) }?.let(::check)
}

/** Lowercase, Devanagari/Gurmukhi digits to 0-9, nukta dropped and nasal marks unified, so spellings compare equal. */
private fun normalize(s: String): String = Normalizer.normalize(s, Normalizer.Form.NFD).lowercase()
    .replace("\u093C", "").replace("\u0A3C", "").replace('\u0901', '\u0902')
    .map { c -> if (c.isDigit()) Character.getNumericValue(c).digitToChar() else c }.joinToString("")
    .replace(Regex("(?<=\\d),(?=\\d)"), "")

private fun words(s: String) = Regex("[\\p{L}\\p{M}\\p{N}]+").findAll(normalize(s).replace("'", "").replace("’", "")).map { it.value }.toList()

private fun norm(vararg s: String) = s.map { normalize(it) }.toSet()

private fun numbers(s: String) = Regex("\\d+(\\.\\d+)?").findAll(s).map { it.value.toBigDecimal().stripTrailingZeros().toPlainString() }.toSet()
private fun amounts(s: String) = Regex("(?:₹|\\brs\\.?|\\binr)\\s*(\\d+(?:\\.\\d+)?)").findAll(s)
    .map { it.groupValues[1].toBigDecimal().stripTrailingZeros().toPlainString() }.toSet()

private val YES = norm("yes", "yeah", "yep", "haan", "han", "haa", "ha", "haanji", "ok", "okay", "theek", "thik", "sahi", "karo", "kardo",
    "sure", "bilkul", "हाँ", "हा", "हांजी", "ठीक", "सही", "करो", "बिल्कुल", "ओके", "यस", "ਹਾਂ", "ਹਾਂਜੀ", "ਠੀਕ", "ਕਰੋ")
private val YES_PHRASES = norm("kar do", "kar dijiye", "kar dein", "bhej do", "bhej dijiye", "कर दो", "कर दीजिए", "कर दीजिये",
    "भेज दो", "भेज दीजिए", "ਕਰ ਦਿਓ", "ਕਰ ਦੋ", "ਭੇਜ ਦਿਓ")

/** Refusals, plus questions and conditions ("yes but change the time"), which need another round, not a tap. */
private val BLOCKERS = norm("no", "not", "nope", "nah", "na", "naa", "nahi", "nahin", "nai", "nahi", "mat", "dont", "never", "cancel", "stop", "wait",
    "ruko", "rukiye", "ruk", "chhodo", "chodo", "galat", "wrong", "नहीं", "नही", "ना", "न", "मत", "रुको", "रुकिए", "रुक", "छोड़ो", "गलत", "कैंसल", "कैंसिल",
    "ਨਹੀਂ", "ਨਹੀ", "ਨਾ", "ਮਤ", "ਰੁਕੋ", "ਗਲਤ",
    "kya", "kyun", "kyu", "kitna", "kitne", "kitni", "kaun", "what", "why", "who", "which", "how", "क्या", "क्यों", "कितना", "कितने", "कितनी", "कौन", "ਕੀ", "ਕਿੰਨੇ",
    "lekin", "magar", "but", "pehle", "badal", "badlo", "change", "instead", "लेकिन", "मगर", "पहले", "बदल", "बदलो", "ਪਰ", "ਪਹਿਲਾਂ")
private val BLOCKER_PHRASES = norm("rehne do", "band karo", "रहने दो", "बंद करो", "ਰਹਿਣ ਦਿਓ")
private val EMPHATIC_NA = norm("na", "ना")
private val BEFORE_EMPHATIC_NA = norm("do", "haan", "han", "दो", "हाँ")

private val COMMIT_LABEL = Regex(
    """\b(pay|send|transfer|book|buy|order now|place order|checkout|submit|request|confirm|proceed to pay|pay now)\b|""" +
        norm("भेजें", "भेजो", "भुगतान", "पैसे भेज", "बुक करें", "ऑर्डर करें", "जमा करें", "सबमिट", "पुष्टि", "खरीदें", "ਭੇਜੋ", "ਭੁਗਤਾਨ", "ਬੁੱਕ", "ਜਮ੍ਹਾਂ ਕਰੋ").joinToString("|"))
private val COMMIT_QUESTION = Regex(
    """\b(pay|payment|send|transfer|book|booking|buy|order|submit|request|confirm|bhej\w*|jama|kharid\w*)\b|""" +
        norm("भेज", "भुगतान", "पेमेंट", "पे कर", "बुक", "ऑर्डर", "आर्डर", "जमा", "सबमिट", "खरीद", "कन्फर्म", "ट्रांसफर",
            "ਭੇਜ", "ਭੁਗਤਾਨ", "ਪੇਮੈਂਟ", "ਬੁੱਕ", "ਆਰਡਰ", "ਜਮ੍ਹਾ", "ਸਬਮਿਟ", "ਖਰੀਦ").joinToString("|"))
private val ONLY_AMOUNT = Regex("""(₹|rs\.?|inr)\s*\d+(\.\d+)?""")
private val SLIDER = Regex("""\b(swipe|slide|drag)\b""", RegexOption.IGNORE_CASE)
