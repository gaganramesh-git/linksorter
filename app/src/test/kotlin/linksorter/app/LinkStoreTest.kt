package linksorter.app

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import linksorter.core.Category
import linksorter.core.ChatLink
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.LocalDateTime
import java.time.ZoneId

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class LinkStoreTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val store = LinkStore(context, name = null)
    private val date = LocalDateTime.of(2026, 7, 1, 10, 0)

    private fun chat(vararg n: Int) = n.map { ChatLink("https://a.com/$it", "a.com/$it", Category.UNSURE, date.plusMinutes(it.toLong())) }

    @Test fun `importing twice adds nothing and keeps what the user chose`() {
        assertEquals(3, store.insertAll(chat(1, 2, 3)).size)
        val (first, second) = store.all()
        store.setDone(first.id, true)
        store.setCategory(second.id, "Jobs")
        store.markSeen(second.id)

        assertEquals(listOf("a.com/4"), store.insertAll(chat(1, 2, 3, 4)).map { it.key })
        assertFalse(store.all().any { it.id == first.id }) // done links don't come back
        assertEquals("Jobs" to true, store.get(second.id)!!.let { it.category to it.seen })
        assertEquals(4, store.keys().size)
    }

    @Test fun `an import keeps the date of the message`() {
        store.insertAll(chat(1))
        assertEquals(date.plusMinutes(1).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli(), store.all().single().createdAt)
    }

    @Test fun `an import that fails halfway saves nothing`() {
        val broken = object : AbstractList<ChatLink>() {
            override val size = 3
            override fun get(index: Int) = if (index < 2) chat(index).single() else error("stopped")
        }
        assertThrows(IllegalStateException::class.java) { store.insertAll(broken) }
        assertTrue(store.all().isEmpty())
    }

    @Test fun `updating the app keeps links saved by the previous version`() {
        context.openOrCreateDatabase("old.db", Context.MODE_PRIVATE, null).use { db ->
            db.execSQL(
                """CREATE TABLE links (id INTEGER PRIMARY KEY AUTOINCREMENT, dupe_key TEXT NOT NULL UNIQUE, url TEXT NOT NULL,
                   title TEXT, description TEXT, category TEXT NOT NULL, fetched INTEGER NOT NULL DEFAULT 0, seen INTEGER NOT NULL DEFAULT 0,
                   created_at INTEGER NOT NULL, done INTEGER NOT NULL DEFAULT 0, user_set INTEGER NOT NULL DEFAULT 0)""",
            )
            db.execSQL("INSERT INTO links (dupe_key, url, title, category, fetched, created_at, user_set) VALUES ('a.com/1', 'https://a.com/1', 'Old', 'JOBS', 1, 5, 1)")
            db.version = 2
        }
        val old = LinkStore(context, "old.db")
        assertEquals("Old" to "Jobs", old.all().single().let { it.title to it.category })
        assertEquals(1, old.insertAll(chat(1, 2)).size)
    }

    @Test fun `the digest mixes new and old and changes every night`() {
        store.insertAll(chat(1, 2, 3))
        (11..14).forEach { store.insert("https://b.com/$it", "b.com/$it", "AI & software") }
        val monday = store.digest()
        store.markShown(monday)
        val tuesday = store.digest()
        listOf(monday, tuesday).forEach { night ->
            assertEquals(3, night.size)
            assertEquals(2, night.count { "b.com" in it.url })
        }
        assertTrue("same links two nights running", monday.none { m -> tuesday.any { it.id == m.id } })
    }

    @Test fun `links never shown come before repeats, even when few are new`() {
        store.insertAll(chat(1, 2, 3))
        (11..13).forEach { store.insert("https://b.com/$it", "b.com/$it", "AI & software") }
        val shown = mutableSetOf<Long>()
        repeat(2) { store.digest().also(store::markShown).forEach { assertTrue("${it.url} came back early", shown.add(it.id)) } }
        assertEquals(6, shown.size)
        assertEquals(3, store.digest().size) // then it starts again
    }

    @Test fun `the digest fills up when there is only one kind`() {
        store.insertAll(chat(1, 2, 3, 4))
        assertEquals(3, store.digest().size)
    }

    @Test fun `a refused fetch keeps the link as it was and stops after three tries`() {
        val id = store.insert("https://a.com/1", "a.com/1", "Learning")!!
        repeat(3) {
            assertEquals(1, store.waiting().size)
            store.saveFetch(id, null, null, "Unsure", settled = false)
        }
        assertTrue(store.waiting().isEmpty())
        val link = store.get(id)!!
        assertNull(link.title)
        assertEquals("Learning", link.category)
    }

    @Test fun `a fetch re-sorts a link unless the user moved it`() {
        val id = store.insert("https://a.com/1", "a.com/1", "Unsure")!!
        store.saveFetch(id, "Title", "Text", "AI & software", settled = true)
        assertEquals("AI & software", store.get(id)!!.category)
        store.setCategory(id, "Jobs")
        store.saveFetch(id, "Title", "Text", "AI & software", settled = true)
        assertEquals("Jobs", store.get(id)!!.category)
        assertFalse(store.get(id)!!.waiting)
    }

    @Test fun `a backup brings everything back on another phone`() {
        store.insertAll(chat(1, 2))
        val id = store.insert("https://b.com/ರಂಗೋಲಿ?q=1", "b.com/ರಂಗೋಲಿ?q=1", "Unsure")!!
        store.saveFetch(id, "ಚುಕ್ಕಿ \"ರಂಗೋಲಿ\" 🌸", null, "Rangoli", settled = true, meaning = FloatArray(384) { 1f })
        store.setCategory(id, "My art")
        store.setDone(store.all().first { it.url.endsWith("/1") }.id, true)
        store.markSeen(id)
        store.markShown(store.digest())

        val other = LinkStore(context, name = null)
        assertEquals(3, other.restore(store.backup()))
        fun LinkStore.kept() = everything().map { it.copy(id = 0) }.sortedBy { it.url }
        assertEquals(store.kept(), other.kept())
        assertEquals(store.keys(), other.keys())
        assertEquals(1, other.unread().size) // the model reads it again
        other.saveFetch(other.everything().first { it.category == "My art" }.id, "x", null, "Jobs", settled = true)
        assertTrue(other.everything().any { it.category == "My art" }) // still counts as the user's own choice
    }

    @Test fun `restoring keeps what is already here and adds nothing twice`() {
        store.insertAll(chat(1, 2))
        val backup = store.backup()
        store.setCategory(store.all().first().id, "Jobs")
        val before = store.everything()
        assertEquals(0, store.restore(backup))
        assertEquals(before, store.everything())
    }

    @Test fun `a damaged or foreign file changes nothing`() {
        store.insertAll(chat(1, 2, 3))
        val good = store.backup()
        val other = LinkStore(context, name = null)
        for (bad in listOf("", "hello", "[]", "{}", good.dropLast(20), good.replace("linksorter", "other"), good.replace("\"version\":1", "\"version\":2"), good.replaceFirst("\"url\"", "\"nope\""))) {
            assertThrows(bad.take(30), org.json.JSONException::class.java) { other.restore(bad) }
        }
        assertTrue(other.everything().isEmpty())
    }

    @Test fun `only web links and sensible values get in from a backup`() {
        val far = Long.MAX_VALUE
        fun link(url: String) = """{"url":"$url","category":" ","tries":-9,"seen":7,"created_at":$far,"last_shown":$far}"""
        val urls = listOf("https://ok.com/1", "javascript:alert(1)", "file:///data/data/x", "intent://x#Intent;end", "content://a.b/c", "")
        assertEquals(1, store.restore("""{"app":"linksorter","version":1,"links":[${urls.joinToString(transform = ::link)}]}"""))
        val link = store.everything().single()
        assertEquals("https://ok.com/1", link.url)
        assertEquals("Unsure", link.category)
        assertTrue(link.waiting && !link.seen && link.createdAt <= System.currentTimeMillis())
        assertTrue(store.tonight(System.currentTimeMillis() + 24 * 60 * 60 * 1000L) == null) // a date in the future would freeze Tonight
    }
}
