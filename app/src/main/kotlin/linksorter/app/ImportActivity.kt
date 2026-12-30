package linksorter.app

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.text.format.DateFormat
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.core.content.IntentCompat
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import linksorter.core.ChatLink
import linksorter.core.parseChat
import java.io.BufferedInputStream
import java.io.FilterInputStream
import java.io.IOException
import java.io.InputStream
import java.time.LocalDateTime
import java.util.zip.ZipInputStream

private const val MAX_CHAT_BYTES = 20_000_000L // far above a normal export; stops a hostile file filling memory

/** Reads an exported chat (plain text, or a zip holding one). Nothing but its links is kept. */
internal fun readChat(input: InputStream, dayFirst: Boolean): List<ChatLink> {
    val stream = BufferedInputStream(input)
    stream.mark(2)
    val isZip = stream.read() == 'P'.code && stream.read() == 'K'.code
    stream.reset()
    if (!isZip) return parseChat(Capped(stream).bufferedReader().lineSequence(), dayFirst)
    val zip = ZipInputStream(stream)
    val text = Capped(zip)
    return generateSequence { zip.nextEntry }
        .filter { it.name.endsWith(".txt", ignoreCase = true) }
        .flatMap { parseChat(text.bufferedReader().lineSequence(), dayFirst) }
        .toList()
}

private class Capped(input: InputStream) : FilterInputStream(input) {
    private var left = MAX_CHAT_BYTES
    private fun count(n: Int) = n.also { left -= it; if (left < 0) throw IOException("chat file too large") }
    override fun read() = super.read().also { if (it >= 0) count(1) }
    override fun read(b: ByteArray, off: Int, len: Int) = count(super.read(b, off, len))
}

/** Links from the last six months; ones with an unreadable date count too, so none is dropped silently. */
internal fun recent(links: List<ChatLink>, now: LocalDateTime) = links.filter { it.sentAt?.isAfter(now.minusMonths(6)) != false }

private sealed interface ImportState {
    data object Reading : ImportState
    data object Unreadable : ImportState
    class Found(val total: Int, val new: List<ChatLink>) : ImportState
    class Done(val added: List<ChatLink>) : ImportState
}

/** Opened by sharing WhatsApp's "Export chat" here. Shows what was found and saves nothing until the user agrees. */
class ImportActivity : ComponentActivity() {
    private var state by mutableStateOf<ImportState>(ImportState.Reading)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        lifecycleScope.launch { state = withContext(Dispatchers.IO) { read() } }
        show {
            Scaffold(containerColor = Ink) { padding ->
                Column(Modifier.padding(padding).fillMaxSize().verticalScroll(rememberScrollState()).padding(24.dp)) {
                    when (val s = state) {
                        ImportState.Reading -> CircularProgressIndicator()
                        ImportState.Unreadable -> Message(stringResource(R.string.import_unreadable), stringResource(R.string.import_unreadable_help))
                        is ImportState.Found -> Found(s, ::save, ::finish)
                        is ImportState.Done -> Summary(s.added)
                    }
                }
            }
        }
    }

    private fun read(): ImportState = try {
        val files = IntentCompat.getParcelableArrayListExtra(intent, Intent.EXTRA_STREAM, Uri::class.java)
            ?: listOfNotNull(IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java))
        val dayFirst = DateFormat.getDateFormatOrder(this).first() == 'd'
        val links = files
            // content: only, so another app can't point us at our own private files. Skip photos exported alongside.
            .filter { it.scheme == "content" && contentResolver.getType(it)?.substringBefore('/') !in setOf("image", "video", "audio") }
            .flatMap { uri -> contentResolver.openInputStream(uri)?.use { readChat(it, dayFirst) }.orEmpty() }
            .distinctBy { it.key }
        val saved = LinkStore.get(this).keys()
        ImportState.Found(links.size, links.filter { it.key !in saved })
    } catch (e: IOException) {
        ImportState.Unreadable
    } catch (e: SecurityException) {
        ImportState.Unreadable
    }

    private fun save(links: List<ChatLink>) {
        state = ImportState.Reading
        lifecycleScope.launch {
            val added = withContext(Dispatchers.IO) { LinkStore.get(this@ImportActivity).insertAll(links) }
            QueueWorker.enqueue(this@ImportActivity)
            DigestWorker.schedule(this@ImportActivity)
            state = ImportState.Done(added)
        }
    }

    @Composable
    private fun Summary(added: List<ChatLink>) {
        Message(
            pluralStringResource(R.plurals.import_done, added.size, added.size),
            stringResource(R.string.import_titles),
        )
        Button(onClick = { startActivity(Intent(this@ImportActivity, MainActivity::class.java)); finish() }) {
            Text(stringResource(R.string.import_show))
        }
    }
}

@Composable
private fun Message(title: String, body: String) {
    Text(title, style = MaterialTheme.typography.headlineSmall)
    Text(body, Modifier.padding(vertical = 16.dp))
}

@Composable
private fun Found(found: ImportState.Found, onImport: (List<ChatLink>) -> Unit, onCancel: () -> Unit) {
    if (found.new.isEmpty()) {
        if (found.total == 0) {
            Message(stringResource(R.string.import_none), stringResource(R.string.import_none_help))
        } else {
            Message(pluralStringResource(R.plurals.import_found, found.total, found.total), stringResource(R.string.import_all_saved))
        }
        Button(onClick = onCancel) { Text(stringResource(R.string.close)) }
        return
    }
    val lately = remember(found) { recent(found.new, LocalDateTime.now()) }
    var everything by remember(found) { mutableStateOf(lately.isEmpty()) }
    val chosen = if (everything) found.new else lately

    Message(
        pluralStringResource(R.plurals.import_found, found.total, found.total),
        stringResource(R.string.import_new, found.total - found.new.size, found.new.size),
    )
    if (lately.isNotEmpty() && lately.size < found.new.size) {
        Choice(stringResource(R.string.import_recent, lately.size), !everything) { everything = false }
        Choice(stringResource(R.string.import_everything, found.new.size), everything) { everything = true }
    }
    Text(stringResource(R.string.import_privacy), Modifier.padding(vertical = 16.dp), style = MaterialTheme.typography.bodySmall)
    Button(onClick = { onImport(chosen) }) { Text(pluralStringResource(R.plurals.import_button, chosen.size, chosen.size)) }
    TextButton(onClick = onCancel) { Text(stringResource(R.string.cancel)) }
}

@Composable
private fun Choice(text: String, selected: Boolean, onSelect: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().selectable(selected, role = Role.RadioButton, onClick = onSelect).padding(vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RadioButton(selected, onClick = null)
        Text(text, Modifier.padding(start = 12.dp))
    }
}
