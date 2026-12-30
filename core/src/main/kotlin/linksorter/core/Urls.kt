package linksorter.core

private val URL_IN_TEXT = Regex("""(?i)\b(?:https?://|www\.)[^\s<>"']+""")
private const val TRAILING_JUNK = ".,;:!?'\"*>]}"

// Query params that only track the share and never change the page.
private val TRACKING_PARAMS = setOf(
    "fbclid", "gclid", "dclid", "msclkid", "igsh", "igshid", "si", "feature", "trk", "trackingid",
    "refid", "lipi", "ref", "ref_", "ref_src", "ref_url", "mc_cid", "mc_eid", "_ga", "crid", "sprefix",
    "source", "lid", "marketplace", "cmpid", "hl", "share_id", "spm", "smid", "mibextid", "rdid", "share_url",
)
private val TWITTER_HOSTS = setOf("x.com", "twitter.com", "mobile.twitter.com", "mobile.x.com", "www.twitter.com", "www.x.com")

// Any app can send us text, so bound the work: real captions and URLs are far shorter than this.
private const val MAX_SHARED_TEXT = 10_000
const val MAX_URL_LENGTH = 4_096

/** Pulls the first http(s) link out of whatever text a share sheet handed us. Null if there is none. */
fun extractUrl(sharedText: CharSequence?): String? = extractUrls(sharedText?.take(MAX_SHARED_TEXT) ?: "").firstOrNull()

/** Every http(s) link in [text], in order. */
fun extractUrls(text: CharSequence): Sequence<String> = URL_IN_TEXT.findAll(text).mapNotNull { trimUrl(it.value) }

private fun trimUrl(raw: String): String? {
    // Drop punctuation the sentence put after the link, but keep balanced parens like wiki/Foo_(bar).
    // One pass from the end with running counts, so long junk runs stay linear.
    var opens = raw.count { it == '(' }
    var closes = raw.count { it == ')' }
    var end = raw.length
    while (end > 0) {
        val c = raw[end - 1]
        when {
            c in TRAILING_JUNK -> end--
            c == ')' && closes > opens -> { closes--; end-- }
            else -> break
        }
    }
    var url = raw.substring(0, end)
    if (url.startsWith("www.", ignoreCase = true)) url = "https://$url"
    return if (url.length <= MAX_URL_LENGTH && parse(url) != null) url else null
}

/** The link with tracking params removed. Scheme and host are lower-cased; path, order and fragment are kept. */
fun cleanUrl(url: String): String? {
    val p = parse(url) ?: return null
    val path = if (p.host.contains("amazon.")) p.path.replace(Regex("/ref=[^/]*$"), "") else p.path
    val query = p.query.filterNot { isTracking(it.first, p.host) }
    return buildString {
        append(p.scheme).append("://").append(p.host).append(path)
        if (query.isNotEmpty()) append('?').append(query.joinToString("&") { it.second })
        if (p.fragment != null) append('#').append(p.fragment)
    }
}

/** Two links with the same key are the same thing: no scheme, no www/m., x.com for twitter, sorted params. */
fun dupeKey(url: String): String? {
    val p = parse(cleanUrl(url) ?: return null) ?: return null
    var host = p.host.removePrefix("www.").removePrefix("m.").removePrefix("mobile.")
    if (host == "twitter.com") host = "x.com"
    var path = p.path.trimEnd('/')
    var query = p.query
    if (host == "youtu.be" && path.length > 1) {
        query = listOf("v" to "v=${path.drop(1)}") + query
        host = "youtube.com"; path = "/watch"
    }
    // SPA routes like /#/careers are real addresses; other fragments are just scroll positions.
    val fragment = p.fragment?.takeIf { it.startsWith("/") || it.startsWith("!") }
    return buildString {
        append(host).append(path)
        if (fragment != null) append("/#").append(fragment)
        if (query.isNotEmpty()) append('?').append(query.sortedBy { it.second }.joinToString("&") { it.second })
    }
}

private fun isTracking(name: String, host: String): Boolean {
    val n = name.lowercase()
    if (n.startsWith("utm_")) return true
    if ((n == "s" || n == "t") && host in TWITTER_HOSTS) return true // on YouTube t= is a timestamp, so keep it there
    return n in TRACKING_PARAMS
}

private class Parts(val scheme: String, val host: String, val path: String, val query: List<Pair<String, String>>, val fragment: String?)

private val URL_PARTS = Regex("""^(?i)(https?)://([^/?#\s]+)([^?#]*)(?:\?([^#]*))?(?:#(.*))?$""")

private fun parse(url: String): Parts? {
    if (url.length > MAX_URL_LENGTH) return null
    val m = URL_PARTS.matchEntire(url.trim()) ?: return null
    val host = m.groupValues[2].lowercase()
    if (host.contains('@') || !host.contains('.')) return null
    val query = m.groups[4]?.value?.split('&')?.filter { it.isNotEmpty() }?.map { it.substringBefore('=') to it } ?: emptyList()
    return Parts(m.groupValues[1].lowercase(), host, m.groupValues[3], query, m.groups[5]?.value)
}
