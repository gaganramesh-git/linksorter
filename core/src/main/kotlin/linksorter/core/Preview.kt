package linksorter.core

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.jsoup.Jsoup

/** What we know about a page. [blocked] means we got a login wall, bot check or nothing at all. */
data class Preview(val title: String?, val description: String?, val blocked: Boolean = false, val image: String? = null)

private val BLOCKED_TITLE = Regex(
    """(?i)^(log ?in|sign ?in|just a moment|attention required|access denied|page not found|404|403|error)(\s*[-|•·:!.]|\s*$)|\blog ?in (or|to)\b|^(reddit|instagram|facebook|youtube)$""",
)
private val BLOCKED_BODY = Regex("""(?i)checking your browser|enable javascript and cookies|verify you are human|captcha""")

/** Reads og:/twitter:/plain meta tags. Never throws: bad input gives a blocked, empty preview. */
fun parseHtml(html: String?): Preview = runCatching {
    if (html.isNullOrBlank()) return@runCatching Preview(null, null, blocked = true)
    val doc = Jsoup.parse(html.take(MAX_HTML))
    fun meta(vararg keys: String) = keys.firstNotNullOfOrNull { k ->
        doc.selectFirst("meta[property=$k], meta[name=$k]")?.attr("content")?.tidy()
    }
    val title = meta("og:title", "twitter:title") ?: doc.title().tidy()
    val description = meta("og:description", "twitter:description", "description")
    val blocked = (title == null && description == null) ||
        looksBlocked(title) ||
        BLOCKED_BODY.containsMatchIn(doc.body()?.text()?.take(2000) ?: "")
    Preview(title, description, blocked, meta("og:image", "twitter:image")?.takeIf { it.startsWith("https://") })
}.getOrElse { Preview(null, null, blocked = true) }

/** Reads an oEmbed reply. YouTube sends a title; X doesn't, so there the author is the title and the post the description. */
fun parseOEmbed(json: String?): Preview = runCatching {
    val obj = Json.parseToJsonElement(json!!) as JsonObject
    val author = obj["author_name"]?.jsonPrimitive?.content?.tidy()
    obj["title"]?.jsonPrimitive?.content?.tidy()?.let { return@runCatching Preview(it, author, image = obj["thumbnail_url"]?.jsonPrimitive?.content) }
    val html = obj["html"]?.jsonPrimitive?.content ?: ""
    val doc = Jsoup.parse(html)
    val text = (doc.selectFirst("blockquote p") ?: doc.body()).text().tidy()
    Preview(author, text, blocked = text == null)
}.getOrElse { Preview(null, null, blocked = true) }

/** True for titles of login walls, bot checks and error pages. */
fun looksBlocked(title: String?) = title != null && BLOCKED_TITLE.containsMatchIn(title)

private const val MAX_HTML = 2_000_000

private fun String.tidy(): String? = replace(Regex("\\s+"), " ").trim().ifEmpty { null }
