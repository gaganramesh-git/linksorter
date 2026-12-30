package linksorter.app

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.work.testing.WorkManagerTestInitHelper
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.ByteArrayOutputStream
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ImportTest {
    @get:Rule val compose = createEmptyComposeRule()
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val chatUri = Uri.parse("content://com.whatsapp.provider.media/export_chat/1")

    private fun line(date: LocalDateTime, text: String) = date.format(DateTimeFormatter.ofPattern("dd/MM/yyyy, HH:mm")) + " - Me: $text\n"
    private val now = LocalDateTime.now()
    private val chat = line(now.minusYears(1), "https://a.com/old") +
        line(now.minusDays(2), "job, apply by Friday https://www.instagram.com/reel/ABC123/") +
        line(now.minusDays(1), "https://www.amazon.in/dp/B0X and https://a.com/new")

    @Before fun noRealBackgroundWork() = WorkManagerTestInitHelper.initializeTestWorkManager(context)

    @Test fun `an exported chat is shown first and saved only after import is tapped`() {
        shadowOf(context.contentResolver).registerInputStream(chatUri, chat.byteInputStream())
        val intent = Intent(context, ImportActivity::class.java).setAction(Intent.ACTION_SEND_MULTIPLE).setType("text/*")
            .putParcelableArrayListExtra(Intent.EXTRA_STREAM, arrayListOf(chatUri))
        ActivityScenario.launch<ImportActivity>(intent).use {
            compose.waitUntil(5_000) { compose.onAllNodesWithText("Found 4 links").fetchSemanticsNodes().isNotEmpty() }
            assertTrue(LinkStore.get(context).keys().isEmpty())
            compose.onNodeWithText("Last 6 months (3)").assertExists()
            compose.onNodeWithText("Everything (4)").performClick()
            compose.onNodeWithText("Import 4 links").performScrollTo().performClick()
            compose.waitUntil(5_000) { compose.onAllNodesWithText("4 links imported").fetchSemanticsNodes().isNotEmpty() }
        }
        val saved = LinkStore.get(context).all().associate { it.url to it.category }
        assertEquals(4, saved.size)
        assertEquals("Jobs", saved["https://www.instagram.com/reel/ABC123/"])
        assertEquals("Shopping deals", saved["https://www.amazon.in/dp/B0X"])
    }

    @Test fun `a chat file shared like a link is passed to the import screen`() {
        val type = object : android.content.ContentProvider() {
            override fun onCreate() = true
            override fun getType(uri: Uri) = "text/plain"
            override fun query(u: Uri, p: Array<String>?, s: String?, a: Array<String>?, o: String?) = null
            override fun insert(u: Uri, v: android.content.ContentValues?) = null
            override fun delete(u: Uri, s: String?, a: Array<String>?) = 0
            override fun update(u: Uri, v: android.content.ContentValues?, s: String?, a: Array<String>?) = 0
        }
        org.robolectric.shadows.ShadowContentResolver.registerProviderInternal(chatUri.authority, type)
        val share = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_STREAM, chatUri).putExtra(Intent.EXTRA_TEXT, "Chat history")
        val activity = Robolectric.buildActivity(ShareActivity::class.java, share).create().get()
        val next = shadowOf(activity).nextStartedActivity
        assertEquals(ImportActivity::class.java.name, next.component!!.className)
        assertTrue(next.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION != 0)
    }

    @Test fun `a file of unknown type is a chat unless a link came with it`() {
        fun opened(text: String): String? {
            val share = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_STREAM, Uri.parse("content://unknown/1")).putExtra(Intent.EXTRA_TEXT, text)
            return shadowOf(Robolectric.buildActivity(ShareActivity::class.java, share).create().get()).nextStartedActivity?.component?.className
        }
        assertEquals(ImportActivity::class.java.name, opened("Chat history"))
        assertEquals(null, opened("look https://a.com/1"))
        assertTrue("a.com/1" in LinkStore.get(context).keys())
    }

    @Test fun `android offers the app for every way a chat might be shared`() {
        listOf(
            Intent.ACTION_SEND_MULTIPLE to "text/*", Intent.ACTION_SEND_MULTIPLE to "text/plain", Intent.ACTION_SEND_MULTIPLE to "*/*",
            Intent.ACTION_SEND_MULTIPLE to "application/zip", Intent.ACTION_SEND to "application/zip", Intent.ACTION_SEND to "text/plain",
        ).forEach { (action, type) ->
            val found = context.packageManager.queryIntentActivities(Intent(action).setType(type).setPackage(context.packageName), 0)
            assertEquals("$action $type", 1, found.size)
        }
    }

    @Test fun `a zipped export reads the same as a plain one`() {
        val zip = ByteArrayOutputStream().also { out ->
            ZipOutputStream(out).use { z ->
                z.putNextEntry(ZipEntry("IMG-1.jpg")); z.write(ByteArray(100_000)); z.closeEntry()
                z.putNextEntry(ZipEntry("WhatsApp Chat with Me.txt")); z.write(chat.toByteArray()); z.closeEntry()
            }
        }.toByteArray()
        val plain = readChat(chat.byteInputStream(), dayFirst = true)
        assertEquals(4, plain.size)
        assertEquals(plain, readChat(zip.inputStream(), dayFirst = true))
        assertTrue(readChat("".byteInputStream(), dayFirst = true).isEmpty())
    }

    @Test fun `a site that refuses us is paused while the others finish`() {
        fun links(host: String) = (1..50).map { Link(0, "https://$host/$it", null, null, "Unsure", seen = false, createdAt = 0, waiting = true, shown = false, done = false) }
        val asked = ConcurrentHashMap<String, AtomicInteger>()
        val running = ConcurrentHashMap<String, AtomicInteger>()
        val most = AtomicInteger()
        runBlocking {
            fetchAll(links("blocked.com") + links("a.com") + links("b.com")) { link ->
                val host = Uri.parse(link.url).host!!
                asked.getOrPut(host) { AtomicInteger() }.incrementAndGet()
                val now = running.getOrPut(host) { AtomicInteger() }
                most.accumulateAndGet(now.incrementAndGet(), ::maxOf)
                Thread.sleep(2)
                now.decrementAndGet()
                host != "blocked.com"
            }
        }
        assertEquals(50, asked["a.com"]!!.get())
        assertEquals(50, asked["b.com"]!!.get())
        assertTrue("asked ${asked["blocked.com"]} times", asked["blocked.com"]!!.get() <= 26)
        assertTrue("$most at once on one site", most.get() <= 6)
    }

    @Test fun `private posts saved together don't stop the rest of their site`() {
        val links = (1..50).map { Link(it.toLong(), "https://a.com/$it", null, null, "Unsure", seen = false, createdAt = 0, waiting = true, shown = false, done = false) }
        val asked = ConcurrentHashMap.newKeySet<Long>()
        runBlocking { fetchAll(links) { asked.add(it.id); it.id > 15 } }
        assertEquals(50, asked.size)
    }
}
