package linksorter.app

import linksorter.core.Preview
import linksorter.core.parseHtml
import linksorter.core.parseOEmbed
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.Inet6Address
import java.net.InetAddress
import java.net.URL
import java.net.URLEncoder

/** Downloads one page's preview. Only ever fetches the single link the user shared. */
object Fetcher {
    private const val MAX_BYTES = 3_000_000
    private val X_HOSTS = setOf("x.com", "twitter.com", "www.x.com", "www.twitter.com", "mobile.twitter.com", "mobile.x.com")

    private val YOUTUBE_HOSTS = setOf("youtube.com", "www.youtube.com", "m.youtube.com", "youtu.be")

    /** A page's address after redirects, its preview and the HTTP status. */
    class Page(val url: String, val preview: Preview, val status: Int)

    /** Throws IOException on network trouble. */
    fun fetch(shared: String): Page {
        // Android blocks plain http, and nearly every site serves https; try that instead of failing.
        val url = if (shared.startsWith("http://", ignoreCase = true)) "https://" + shared.substring(7) else shared
        val host = URL(url).host.lowercase()
        // X and YouTube pages come back empty without JavaScript; their public oEmbed endpoints need no key.
        val oembed = when (host) {
            in X_HOSTS -> "https://publish.twitter.com/oembed?omit_script=1&url="
            in YOUTUBE_HOSTS -> "https://www.youtube.com/oembed?format=json&url="
            else -> null
        }
        if (oembed != null) {
            val reply = get(oembed + URLEncoder.encode(url, "UTF-8"))
            return Page(url, parseOEmbed(reply.body), reply.status)
        }
        val reply = get(url)
        return Page(reply.url, parseHtml(reply.body), reply.status)
    }

    private class Reply(val url: String, val bytes: ByteArray, val status: Int) {
        val body get() = String(bytes, Charsets.UTF_8)
    }

    /** A page's picture, as sent by the site, or null. */
    fun picture(url: String): ByteArray? = get(url).takeIf { it.status == 200 }?.bytes

    private fun get(start: String): Reply {
        var current = start
        repeat(5) {
            val target = URL(current)
            // Only public https pages: no ftp/file redirects, and no requests into the user's own network.
            if (target.protocol != "https") throw IOException("not https: ${target.protocol}")
            if (InetAddress.getAllByName(target.host).any { it.isPrivate() }) throw IOException("local address: ${target.host}")
            val conn = target.openConnection() as HttpURLConnection
            try {
                conn.instanceFollowRedirects = false // done by hand so every hop is checked above
                conn.connectTimeout = 10_000
                conn.readTimeout = 15_000
                conn.setRequestProperty("User-Agent", "LinkSorter/0.1 (Android; open source)")
                conn.setRequestProperty("Accept-Language", "en")
                val code = conn.responseCode
                val location = conn.getHeaderField("Location")
                if (code in 300..399 && location != null) {
                    current = URL(URL(current), location).toString()
                    return@repeat
                }
                // shortcut: decodes as UTF-8; pages in other charsets may show odd characters. Upgrade if users report it.
                val stream = if (code >= 400) conn.errorStream else conn.inputStream
                return Reply(current, stream?.use { readCapped(it) } ?: ByteArray(0), code)
            } finally {
                conn.disconnect()
            }
        }
        throw IOException("too many redirects")
    }

    // shortcut: checked before connecting, so DNS rebinding can still slip through; only the page title is ever kept.
    private fun InetAddress.isPrivate() =
        isAnyLocalAddress || isLoopbackAddress || isSiteLocalAddress || isLinkLocalAddress ||
            (this is Inet6Address && (address[0].toInt() and 0xFE) == 0xFC) // IPv6 unique-local fc00::/7

    // InputStream.readNBytes needs Android 13, so read in chunks and stop at the cap.
    private fun readCapped(input: InputStream): ByteArray {
        val out = ByteArrayOutputStream()
        val buf = ByteArray(8192)
        while (out.size() < MAX_BYTES) {
            val n = input.read(buf)
            if (n <= 0) break
            out.write(buf, 0, n)
        }
        return out.toByteArray()
    }
}
