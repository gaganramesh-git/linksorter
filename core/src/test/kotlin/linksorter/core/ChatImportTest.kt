package linksorter.core

import java.time.LocalDateTime
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ChatImportTest {
    private fun parse(chat: String, dayFirst: Boolean = true) = parseChat(chat.lineSequence(), dayFirst)

    @Test fun `android export, several links and lines in one message`() {
        val links = parse(
            """
            30/12/2026, 9:41${'\u202F'}pm - Messages and calls are end-to-end encrypted.
            30/12/2026, 9:42${'\u202F'}pm - Me: https://a.com/1 and https://a.com/2
            second line https://a.com/3
            31/12/2026, 12:05${'\u202F'}am - Me: no link here
            31/12/2026, 21:06 - Me: https://a.com/4?utm_source=x
            """.trimIndent(),
        )
        assertEquals(listOf("https://a.com/1", "https://a.com/2", "https://a.com/3", "https://a.com/4"), links.map { it.url })
        assertEquals(LocalDateTime.of(2026, 12, 30, 21, 42), links[2].sentAt)
        assertEquals(LocalDateTime.of(2026, 12, 31, 21, 6), links[3].sentAt)
    }

    @Test fun `iphone export and dotted or ISO dates`() {
        assertEquals(LocalDateTime.of(2026, 12, 30, 0, 5), parse("\u200E[30/12/26, 12:05:09 AM] Me: https://a.com/1").single().sentAt)
        assertEquals(LocalDateTime.of(2026, 12, 30, 21, 41), parse("30.12.26, 21:41 - Me: https://a.com/1").single().sentAt)
        assertEquals(LocalDateTime.of(2026, 12, 30, 21, 41), parse("2026-12-30, 9:41 p.m. - Me: https://a.com/1").single().sentAt)
    }

    @Test fun `the whole file decides between day-month and month-day`() {
        val american = "3/4/26, 10:00 - Me: https://a.com/1\n3/25/26, 10:00 - Me: hi"
        assertEquals(LocalDateTime.of(2026, 3, 4, 10, 0), parse(american, dayFirst = true).single().sentAt)
        val unclear = "3/4/26, 10:00 - Me: https://a.com/1"
        assertEquals(LocalDateTime.of(2026, 4, 3, 10, 0), parse(unclear, dayFirst = true).single().sentAt)
        assertEquals(LocalDateTime.of(2026, 3, 4, 10, 0), parse(unclear, dayFirst = false).single().sentAt)
    }

    @Test fun `an unknown date format still imports the link`() {
        val link = parse("30 Dec 2026 at 21:41 Me: https://a.com/1").single()
        assertEquals("https://a.com/1", link.url)
        assertNull(link.sentAt)
        assertNull(parse("99/99/26, 10:00 - Me: https://a.com/1").single().sentAt)
    }

    @Test fun `the same link twice is one link with the latest date`() {
        val link = parse("1/12/26, 10:00 - Me: https://twitter.com/a/status/1?s=20\n30/12/26, 10:00 - Me: https://x.com/a/status/1").single()
        assertEquals(LocalDateTime.of(2026, 12, 30, 10, 0), link.sentAt)
    }

    @Test fun `a short note sorts the link, a long conversation does not`() {
        val reel = "https://www.instagram.com/reel/ABC123/"
        assertEquals(Category.JOBS, parse("30/12/26, 10:00 - Me: job, apply by Friday $reel").single().category)
        assertEquals(Category.UNSURE, parse("30/12/26, 10:00 - Me: $reel ${"we talked about the job for a long time ".repeat(3)}").single().category)
        assertEquals(Category.UNSURE, parse("30/12/26, 10:00 - Job Tutorial: $reel").single().category) // sender's name is not a note
    }

    @Test fun `no link is lost in a big chat`() {
        val chat = (1..40_000).asSequence().map { "${it % 28 + 1}/12/2026, 21:41 - Me: look https://example.com/p/$it" }
        val start = System.nanoTime()
        assertEquals(40_000, parseChat(chat, true).size)
        val ms = (System.nanoTime() - start) / 1_000_000
        assertTrue(ms < 20_000, "took $ms ms")
    }
}

class MoreSitesTest {
    @Test fun `youtube oembed gives the title and channel`() {
        val p = parseOEmbed("""{"title":"Kotlin in 100 Seconds","author_name":"Fireship","html":"<iframe></iframe>"}""")
        assertEquals(Preview("Kotlin in 100 Seconds", "Fireship"), p)
    }

    @Test fun `facebook profiles are people, posts and pages like watch are not`() {
        assertEquals(Category.PEOPLE, classify("https://www.facebook.com/zuck", null))
        assertEquals(Category.PEOPLE, classify("https://m.facebook.com/profile.php?id=4", null))
        assertEquals(Category.UNSURE, classify("https://www.facebook.com/share/p/1AbC/", null))
        assertEquals(Category.UNSURE, classify("https://www.facebook.com/watch/?v=1", null))
        assertEquals(Category.UNSURE, classify("https://www.facebook.com/zuck/posts/123", null))
    }

    @Test fun `words in the address sort a page we cannot read`() {
        val reddit = "https://www.reddit.com/r/androiddev/comments/1abc/beginners_guide_to_compose/"
        assertEquals(Category.LEARNING, classify(reddit, null))
        assertEquals(Category.LEARNING, classify(reddit, Preview("Reddit", null))) // a bare site name says nothing
        assertEquals(Category.UNSURE, classify("https://www.instagram.com/reel/DBy6-KlM_nO45/", null)) // an ID is not words
    }
}
