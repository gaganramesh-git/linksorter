package linksorter.core

import java.time.LocalDateTime

/** A link found in an exported chat. [category] is decided here so that no message text leaves the parser. */
data class ChatLink(val url: String, val key: String, val category: Category, val sentAt: LocalDateTime?)

// Android: "30/12/2026, 9:41 pm - Name: text"   iPhone: "[30/12/2026, 9:41:05 PM] Name: text"
private val HEADER = Regex(
    """^\[?(\d{1,4})[./-](\d{1,2})[./-](\d{1,4}),?\s+(\d{1,2})[:.](\d{2})(?:[:.]\d{2})?\s*([ap])?\.?\s?(?:m\.?)?\s*(?:]|-)\s(.*)$""",
    RegexOption.IGNORE_CASE,
)
private val ODD_SPACES = Regex("[\u202F\u00A0]")
private val INVISIBLE = Regex("[\u200E\u200F\uFEFF]")

// A short message around a link ("job, apply by Friday") is a label; a longer one is conversation.
private const val MAX_NOTE = 60

/**
 * Every distinct link in a WhatsApp "Export chat" file. A link sent twice keeps its latest date.
 * Dates are ambiguous (3/4/26), so the whole file decides the order; [dayFirst] breaks a tie.
 */
fun parseChat(lines: Sequence<String>, dayFirst: Boolean): List<ChatLink> {
    class Found(val url: String, val key: String, val category: Category, val stamp: List<Int>?)

    val found = LinkedHashMap<String, Found>()
    val message = StringBuilder()
    var stamp: List<Int>? = null
    var sawDayFirst = false
    var sawMonthFirst = false

    fun finishMessage() {
        val urls = extractUrls(message).toList()
        if (urls.isNotEmpty()) {
            val note = urls.fold(message.toString()) { text, u -> text.replace(u, " ") }.trim().takeIf { it.length <= MAX_NOTE }
            for (raw in urls) {
                val url = cleanUrl(raw) ?: continue
                val key = dupeKey(url) ?: continue
                val byNote = if (note.isNullOrBlank()) Category.UNSURE else classify(url, Preview(null, note))
                found[key] = Found(url, key, if (byNote != Category.UNSURE) byNote else classify(url, null), stamp)
            }
        }
        message.clear()
    }

    for (raw in lines) {
        val line = raw.replace(ODD_SPACES, " ").replace(INVISIBLE, "")
        val header = HEADER.find(line)
        if (header == null) {
            message.append('\n').append(line) // a message can span lines
            continue
        }
        finishMessage()
        val g = header.groupValues
        val (a, b, c) = g.subList(1, 4).map { it.toInt() }
        if (a in 13..31) sawDayFirst = true
        if (b > 12) sawMonthFirst = true
        val hour = g[4].toInt().let { h ->
            when (g[6].lowercase()) {
                "p" -> h % 12 + 12
                "a" -> h % 12
                else -> h
            }
        }
        stamp = listOf(a, b, c, hour, g[5].toInt())
        message.append(g[7].substringAfter(": ")) // drop the sender's name
    }
    finishMessage()

    val useDayFirst = if (sawDayFirst != sawMonthFirst) sawDayFirst else dayFirst
    return found.values.map { ChatLink(it.url, it.key, it.category, it.stamp?.let { s -> toDate(s, useDayFirst) }) }
}

private fun toDate(s: List<Int>, dayFirst: Boolean): LocalDateTime? = runCatching {
    val (a, b, c, hour, minute) = s
    when {
        a > 31 -> LocalDateTime.of(a, b, c, hour, minute) // 2026-12-30
        else -> LocalDateTime.of(if (c < 100) 2000 + c else c, if (dayFirst) b else a, if (dayFirst) a else b, hour, minute)
    }
}.getOrNull()
