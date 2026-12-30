package linksorter.core

/** Declared in tie-break order (SPEC.md): when scores tie, the earlier category wins. */
enum class Category { JOBS, PEOPLE, SHOPPING, LEARNING, TECH, NEWS, ENTERTAINMENT, UNSURE }

/**
 * Sorts a cleaned link.
 * 1. URL rules that are certain (a LinkedIn /jobs/ link is a job) decide straight away.
 * 2. Profile pages are recognised by the title format each site uses.
 * 3. Words saying what *kind* of post it is (tutorial, hiring, meme, deal) decide next, in SPEC tie-break order.
 * 4. Otherwise topic words (python, election, movie) vote, plus one vote for a known news/tech site.
 * Steps 3 and 4 read the page text, or the words in the web address when there is no page text.
 * No votes means UNSURE: a wrong guess is worse than no guess.
 */
fun classify(url: String, preview: Preview?): Category {
    if (url.length > MAX_URL_LENGTH) return Category.UNSURE
    val host = hostOf(url) ?: return Category.UNSURE
    val path = pathOf(url)
    Rules.url.firstOrNull { it.matches(host, path) }?.let { return it.category }

    // Page text comes from any website: cap it so no regex below can be made slow.
    val usable = preview?.takeUnless { it.blocked || looksBlocked(it.title?.take(MAX_TITLE)) }
    val title = usable?.title?.take(MAX_TITLE)
    if (title != null && Rules.profileTitles.any { it.containsMatchIn(title) }) return Category.PEOPLE

    val text = usable?.let { stripBoilerplate("${title.orEmpty()}\n${it.description.orEmpty().take(MAX_DESCRIPTION)}").lowercase() }
        ?.takeIf { it.isNotBlank() }
        ?: slugWords(path)
    if (text != null) {
        // Category is declared in tie-break order, so the first one with a type word wins.
        Category.entries.firstOrNull { cat -> Rules.types[cat].orEmpty().any { matchesWord(text, it) } }?.let { return it }
    }
    val scores = Category.entries.associateWith { cat ->
        Rules.topics[cat].orEmpty().count { text != null && matchesWord(text, it) }
    }.toMutableMap()
    Rules.siteHints.firstOrNull { it.matches(host, path) }?.let { scores[it.category] = scores.getValue(it.category) + 1 }

    val best = scores.filterValues { it > 0 }.entries
        .maxWithOrNull(compareBy<Map.Entry<Category, Int>> { it.value }.thenByDescending { it.key.ordinal })
    return best?.key ?: Category.UNSURE
}

/**
 * One URL rule. [host] matches that host and its subdomains; "*" matches any host; a value ending in
 * "." matches a host prefix ("careers." matches careers.swiggy.com). [path] is a path shape, never a full URL.
 */
data class UrlRule(val category: Category, val host: String, val path: Regex = ANY) {
    fun matches(h: String, p: String): Boolean {
        val hostOk = when {
            host == "*" -> true
            host.endsWith(".") -> h.startsWith(host) || h.startsWith("www.$host")
            else -> h == host || h.endsWith(".$host")
        }
        return hostOk && path.matches(p)
    }

    companion object { val ANY = Regex(".*") }
}

/** Without page text, a path like /how-i-learned-rust still says what the page is about. IDs and short names don't. */
private fun slugWords(path: String): String? = path.split('/')
    .map { segment -> segment.split('-', '_').filter { w -> w.length > 1 && w.all { it.isLetter() } } }
    .filter { it.size >= 3 }
    .joinToString("\n") { it.joinToString(" ") }
    .lowercase().ifEmpty { null }

private const val MAX_TITLE = 500
private const val MAX_DESCRIPTION = 2_000

// Instagram/LinkedIn/YouTube wrap the text in counts, dates and site names; drop them before voting.
private val BOILERPLATE = Regex(
    """(?i)[\d.,]{1,15}\s*[km]?\s+(likes?|comments?|followers?|following|posts?|reposts?)\b|\bon (instagram|linkedin)\b|see instagram photos and videos from|\|\s*linkedin|-\s*youtube\b|\bon (january|february|march|april|may|june|july|august|september|october|november|december) \d+, \d{4}""",
)

private fun stripBoilerplate(text: String) = BOILERPLATE.replace(text, " ")

private val wordCache = HashMap<String, Regex>()

internal fun matchesWord(text: String, keyword: String): Boolean {
    val re = synchronized(wordCache) {
        wordCache.getOrPut(keyword) {
            // Letters/digits at either end must not run into a longer word ("ai" must not match "said").
            val pre = if (keyword.first().isLetterOrDigit()) "(?<![\\p{L}\\p{N}])" else ""
            val post = if (keyword.last().isLetterOrDigit()) "(?![\\p{L}\\p{N}])" else ""
            Regex(pre + Regex.escape(keyword) + post)
        }
    }
    return re.containsMatchIn(text)
}

private val HOST = Regex("""^https?://([^/?#]+)""", RegexOption.IGNORE_CASE)
private val PATH = Regex("""^https?://[^/?#]+([^?#]*)""", RegexOption.IGNORE_CASE)
internal fun hostOf(url: String) = HOST.find(url)?.groupValues?.get(1)?.lowercase()
internal fun pathOf(url: String) = PATH.find(url)?.groupValues?.get(1).orEmpty()
