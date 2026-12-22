package com.sahayak.app

import java.text.Normalizer

/** A request simple enough to run without asking the model. */
data class Instant(val tool: String, val args: Map<String, String>)

/**
 * Whole-phrase matches only: anything longer or unusual goes to the model. Nothing here can pay, send, book or
 * delete, and the result still runs through the same ToolRunner as the model's actions.
 */
fun matchInstant(request: String): Instant? {
    val words = Regex("[\\p{L}\\p{M}\\p{N}]+").findAll(clean(request)).map { it.value }.filter { it !in POLITE }.toList()
    if (words.isEmpty() || words.size > 6) return null
    val said = words.joinToString(" ")
    for ((instant, phrase) in PHRASES) if (phrase.matches(said)) return instant

    val app = OPEN.matchEntire(said)?.let { it.groupValues[1].ifEmpty { it.groupValues[2] } } ?: return null
    if (app.split(" ").size > 3 || app.split(" ").any { it in NOT_AN_APP }) return null
    return Instant("open_app", mapOf("name" to (APP_NAMES[app] ?: app)))
}

private fun clean(s: String) = Normalizer.normalize(s, Normalizer.Form.NFD).lowercase()
    .replace("\u093C", "").replace("\u0A3C", "").replace('\u0901', '\u0902')

private const val DO = "(?: (?:karo|kar do|kardo|karna|jao|chalo|करो|कर दो|जाओ|ਕਰੋ|ਕਰ ਦਿਓ|ਜਾਓ))?"
private const val SCROLL = "(?: scroll| स्क्रॉल| page| screen)?"

private fun phrases(tool: String, arg: Pair<String, String>, vararg patterns: String) =
    patterns.map { Instant(tool, mapOf(arg)) to Regex(clean(it)) }

private const val VOLUME = "(?:awaaz|awaz|aawaz|volume|आवाज|वॉल्यूम|ਆਵਾਜ)"
private const val TORCH = "(?:torch|flashlight|टॉर्च|ਟਾਰਚ)"

private val PHRASES =
    phrases("scroll", "direction" to "down", "scroll down", "(?:neeche|niche|नीचे|ਹੇਠਾਂ)$SCROLL$DO") +
    phrases("scroll", "direction" to "up", "scroll up", "(?:upar|oopar|ऊपर|ਉੱਪਰ)$SCROLL$DO") +
    phrases("press", "key" to "back", "(?:go )?back", "(?:peeche|wapas|vapas|पीछे|वापस|ਪਿੱਛੇ|ਵਾਪਸ) (?:jao|chalo|जाओ|चलो|ਜਾਓ)") +
    phrases("press", "key" to "home", "go home", "(?:go to )?(?:the )?home screen(?: (?:pe|par) (?:jao|chalo))?", "होम स्क्रीन(?: पर जाओ| पे जाओ)?") +
    phrases("volume", "change" to "up", "volume up", "$VOLUME (?:badhao|badha do|tez karo|tez kar do|बढाओ|बढा दो|तेज करो|तेज कर दो|ਵਧਾਓ)") +
    phrases("volume", "change" to "down", "volume down", "$VOLUME (?:kam karo|kam kar do|ghatao|कम करो|कम कर दो|घटाओ|ਘਟਾਓ)") +
    phrases("torch", "state" to "on", "$TORCH (?:on|jalao|jala do|on karo|chalu karo|on kar do|जलाओ|जला दो|चालू करो|ऑन करो|ਜਗਾਓ)") +
    phrases("torch", "state" to "off", "$TORCH (?:off|band karo|band kar do|off karo|bujhao|बंद करो|बंद कर दो|ऑफ करो|ਬੰਦ ਕਰੋ)")

private val OPEN = Regex(clean("open (.+)|(.+?) (?:kholo|khol do|kholdo|open karo|open kar do|खोलो|खोल दो|ਖੋਲ੍ਹੋ|ਖੋਲ੍ਹ ਦਿਓ)"))
private val POLITE = listOf("please", "zara", "thoda", "beta", "ji", "sahayak", "प्लीज", "जरा", "थोडा", "बेटा", "जी", "ਜੀ").map(::clean).toSet()

/** Words that mean "open some thing", not "open this app". */
private val NOT_AN_APP = ("the a my this that it and to in from ye yeh ise isko vo woh wo wala wali aur ka ke ki ko pe par mein me se nahi mat message chat " +
    "photo video file pdf link form page website account door ये यह इसे इसको वो वह और का के की को पे पर में से नहीं मत मैसेज फोटो फाइल लिंक पेज")
    .split(" ").map(::clean).toSet()

private val APP_NAMES = mapOf("व्हाट्सएप" to "WhatsApp", "व्हाट्सऐप" to "WhatsApp", "वाट्सएप" to "WhatsApp", "यूट्यूब" to "YouTube",
    "कैमरा" to "Camera", "क्रोम" to "Chrome", "फोनपे" to "PhonePe", "फोन पे" to "PhonePe", "पेटीएम" to "Paytm", "गैलरी" to "Gallery", "फेसबुक" to "Facebook",
    "सेटिंग्स" to "Settings", "ਵਟਸਐਪ" to "WhatsApp", "ਯੂਟਿਊਬ" to "YouTube").mapKeys { clean(it.key) }
