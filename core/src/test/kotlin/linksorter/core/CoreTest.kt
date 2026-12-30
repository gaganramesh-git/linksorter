package linksorter.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

// The eval harness (G1, G2) covers the URL and preview tables; these pin the rules and limits around them.
class UrlsTest {
    @Test fun `no link in null, blank or plain text`() {
        assertNull(extractUrl(null))
        assertNull(extractUrl("   "))
        assertNull(extractUrl("no link here"))
    }

    @Test fun `only http and https count`() {
        assertNull(extractUrl("javascript:alert(1)"))
        assertNull(extractUrl("ftp://example.com/f"))
        assertNull(cleanUrl("file:///etc/passwd"))
    }

    @Test fun `urls longer than the limit are rejected`() {
        assertNull(extractUrl("https://a.com/" + "x".repeat(MAX_URL_LENGTH)))
        assertNull(cleanUrl("https://a.com/" + "x".repeat(MAX_URL_LENGTH)))
    }

    @Test fun `twitter t is tracking but youtube t is a timestamp`() {
        assertEquals("https://x.com/a/status/1", cleanUrl("https://x.com/a/status/1?t=abc"))
        assertEquals("https://www.youtube.com/watch?v=x&t=42s", cleanUrl("https://www.youtube.com/watch?v=x&t=42s"))
    }

    @Test fun `same post from x, twitter and mobile share one dupe key`() {
        val keys = listOf(
            "https://x.com/a/status/1?s=20",
            "https://twitter.com/a/status/1",
            "https://mobile.twitter.com/a/status/1/",
        ).map { dupeKey(it) }.toSet()
        assertEquals(setOf("x.com/a/status/1"), keys)
    }

    @Test fun `long junk after a link is trimmed quickly`() {
        val ms = timeMs { assertEquals("http://a.b/", extractUrl("http://a.b/" + ")".repeat(500_000))) }
        assertTrue(ms < 500, "took $ms ms")
    }
}

class PreviewTest {
    @Test fun `og tags win over twitter tags and the title`() {
        val p = parseHtml(
            """<title>T</title><meta name="twitter:title" content="TW"><meta property="og:title" content="OG">""",
        )
        assertEquals("OG", p.title)
    }

    @Test fun `login walls and bot checks are blocked, real titles are not`() {
        listOf("Login • Instagram", "Sign in - Google Accounts", "Log in or sign up to view", "Just a moment...")
            .forEach { assertTrue(looksBlocked(it), it) }
        listOf("Error handling in Rust", "Signing in with passkeys explained", "Kotlin - Wikipedia")
            .forEach { assertFalse(looksBlocked(it), it) }
    }

    @Test fun `bad input never throws and is marked blocked`() {
        assertTrue(parseHtml(null).blocked)
        assertTrue(parseOEmbed(null).blocked)
        assertTrue(parseOEmbed("""{"author_name":"a"}""").blocked) // no post text
        assertTrue(parseOEmbed("[1,2]").blocked)
    }
}

class ClassifierTest {
    private fun sort(url: String, title: String? = null, description: String? = null) =
        classify(url, if (title == null && description == null) null else Preview(title, description))

    @Test fun `url rules beat page text`() {
        assertEquals(Category.JOBS, sort("https://www.linkedin.com/jobs/view/1/", "funny meme 😂"))
        assertEquals(Category.SHOPPING, sort("https://www.amazon.in/dp/B0X"))
        assertEquals(Category.UNSURE, sort("https://docs.google.com/document/d/abc/edit", "Learn Kotlin tutorial"))
    }

    @Test fun `profile pages are people even on posts-heavy sites`() {
        assertEquals(Category.PEOPLE, sort("https://www.instagram.com/someone/"))
        assertEquals(Category.PEOPLE, sort("https://example.com/x", "Ann Lee - Engineer at Acme | LinkedIn"))
        assertEquals(Category.UNSURE, sort("https://x.com/someone/status/1")) // a post, not a profile
    }

    @Test fun `a word saying what kind of post it is beats topic words`() {
        assertEquals(Category.LEARNING, sort("https://example.com/a", "Python tutorial", "code, coding, programming in python"))
        assertEquals(Category.ENTERTAINMENT, sort("https://example.com/a", "meme", "when your code compiles, developer life"))
    }

    @Test fun `when two kinds match the spec order decides`() {
        assertEquals(Category.JOBS, sort("https://example.com/a", "We're hiring! Plus 5 interview tips"))
    }

    @Test fun `an article saying refer to is not a job`() {
        assertEquals(Category.LEARNING, sort("https://example.com/a", "Software 2.0", "I sometimes see people refer to neural networks as a machine learning tool to study"))
    }

    @Test fun `ambiguous words alone do not mean shopping`() {
        assertEquals(Category.NEWS, sort("https://example.com/a", "Senate passes budget deal"))
        assertEquals(Category.UNSURE, sort("https://example.com/a", "Thrilled to accept an offer"))
    }

    @Test fun `blocked pages fall back to the site, then unsure`() {
        assertEquals(Category.UNSURE, classify("https://example.com/a", Preview("Login • Instagram", "funny meme 😂")))
        assertEquals(Category.NEWS, classify("https://www.reuters.com/a", Preview("Just a moment...", null)))
    }

    @Test fun `a tech section on a news site counts as tech`() {
        assertEquals(Category.TECH, sort("https://www.moneycontrol.com/technology/some-story.html"))
    }

    @Test fun `no signal means unsure`() {
        assertEquals(Category.UNSURE, sort("https://example.com/a", "✨"))
        assertEquals(Category.UNSURE, sort("not a url"))
    }

    // Regression tests for the review findings: hostile input must stay fast and never throw.
    @Test fun `very long url path does not overflow the stack`() {
        assertEquals(Category.UNSURE, sort("https://a.com" + "/a".repeat(500_000)))
        assertEquals(Category.TECH, sort("https://a.com" + "/a".repeat(1_000) + "/tech/x"))
    }

    @Test fun `huge page text is classified quickly`() {
        val ms = timeMs {
            sort("https://a.com/x", "a - ".repeat(500_000), "1".repeat(2_000_000))
        }
        assertTrue(ms < 1_000, "took $ms ms")
    }
}

private fun timeMs(block: () -> Unit): Long {
    val start = System.nanoTime()
    block()
    return (System.nanoTime() - start) / 1_000_000
}
