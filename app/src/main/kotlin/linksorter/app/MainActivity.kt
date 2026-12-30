package linksorter.app

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.lifecycle.lifecycleScope
import androidx.work.WorkInfo
import androidx.work.WorkManager
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.time.LocalDate
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import linksorter.core.UNSURE

/** Home: a few links to catch up on, then search and everything else. */
class MainActivity : ComponentActivity() {
    private var links by mutableStateOf<List<Link>>(emptyList())
    private var tonight by mutableStateOf<List<Link>>(emptyList())
    private val store by lazy { LinkStore.get(this) }

    // The phone's own file screens: the user picks the place, and the app sees only that one file.
    private val saveBackup = registerForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri != null) inBackground(R.string.backup_failed) {
            val count = store.everything().size
            val backup = store.backup().toByteArray()
            (contentResolver.openOutputStream(uri, "wt") ?: throw IOException("no file")).use { it.write(backup) }
            resources.getQuantityString(R.plurals.backed_up, count, count)
        }
    }
    private val openBackup = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) inBackground(R.string.restore_failed) {
            val added = store.restore((contentResolver.openInputStream(uri) ?: throw IOException("no file")).use(::readBackup))
            if (added > 0) {
                if (store.tonight() == null) store.markShown(store.digest())
                QueueWorker.enqueue(this) // fetches the pictures and re-reads what each link means
            }
            if (added == 0) getString(R.string.restored_none) else resources.getQuantityString(R.plurals.restored, added, added)
        }
    }

    /** Runs [work] off the screen's thread and shows the message it returns, or [failed]. */
    private fun inBackground(failed: Int, work: () -> String) {
        lifecycleScope.launch {
            val message = withContext(Dispatchers.IO) {
                try {
                    work()
                } catch (e: Exception) { // file apps and cloud drives throw all sorts here
                    Log.w("Backup", e)
                    getString(failed)
                }
            }
            Toast.makeText(this@MainActivity, message, Toast.LENGTH_LONG).show()
        }
    }

    private fun pickFile(pick: () -> Unit) = try {
        pick()
    } catch (e: ActivityNotFoundException) {
        Toast.makeText(this, R.string.no_files_app, Toast.LENGTH_LONG).show()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        DigestWorker.schedule(this)
        if (Build.VERSION.SDK_INT >= 33 && !DigestWorker.canNotify(this)) {
            registerForActivityResult(ActivityResultContracts.RequestPermission()) {}
                .launch(Manifest.permission.POST_NOTIFICATIONS)
        }
        if (savedInstanceState == null && (store.waiting().isNotEmpty() || store.unread().isNotEmpty() || store.unpictured().isNotEmpty())) {
            QueueWorker.enqueue(this) // don't sit out a retry delay
        }
        show {
            val snackbar = remember { SnackbarHostState() }
            val scope = rememberCoroutineScope()
            val actions = LinkActions(
                open = ::open,
                move = { link, category ->
                    store.setCategory(link.id, category)
                    // similar links follow the one just moved
                    lifecycleScope.launch(Dispatchers.IO) { Topics.get(this@MainActivity)?.sortAll(store) }
                },
                done = { link ->
                    store.setDone(link.id, !link.done)
                    if (!link.done) scope.launch {
                        snackbar.currentSnackbarData?.dismiss()
                        val result = snackbar.showSnackbar(getString(R.string.marked_done), getString(R.string.undo), duration = SnackbarDuration.Short)
                        if (result == SnackbarResult.ActionPerformed) store.setDone(link.id, false)
                    }
                },
                more = { store.markShown(store.digest()) },
                backUp = { pickFile { saveBackup.launch("LinkSorter-backup-${LocalDate.now()}.json") } },
                restore = { pickFile { openBackup.launch(arrayOf("*/*")) } }, // some apps lose the file's type
            )
            val queue by remember { WorkManager.getInstance(this).getWorkInfosForUniqueWorkFlow(QueueWorker.NAME) }.collectAsState(emptyList())
            val fetching = if (queue.any { it.state == WorkInfo.State.RUNNING }) links.count { it.waiting } else 0
            Scaffold(snackbarHost = { SnackbarHost(snackbar) }, containerColor = Ink) { padding -> Home(links, tonight, fetching, actions, padding) }
        }
    }

    // An import finishes many fetches a second, so changes within a tenth of a second share one re-read.
    private val main = Handler(Looper.getMainLooper())
    private val refreshQueued = AtomicBoolean()
    private val refresh: () -> Unit = {
        if (refreshQueued.compareAndSet(false, true)) main.postDelayed({ refreshQueued.set(false); read() }, 100)
    }

    private fun read() {
        links = store.everything()
        tonight = store.tonight().orEmpty()
    }

    override fun onStart() {
        super.onStart()
        if (store.tonight() == null) store.markShown(store.digest())
        store.onChange = refresh
        read()
    }

    override fun onStop() {
        if (store.onChange === refresh) store.onChange = null // a newer screen may have taken over
        super.onStop()
    }

    private fun open(link: Link) {
        store.markSeen(link.id)
        try {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(link.url)))
        } catch (e: ActivityNotFoundException) {
            Toast.makeText(this, R.string.no_browser, Toast.LENGTH_SHORT).show()
        }
    }
}

private class LinkActions(
    val open: (Link) -> Unit, val move: (Link, String) -> Unit, val done: (Link) -> Unit, val more: () -> Unit,
    val backUp: () -> Unit, val restore: () -> Unit,
)

private const val MAX_BACKUP_BYTES = 50_000_000 // tens of thousands of links; stops a wrong or hostile file filling memory

internal fun readBackup(input: InputStream): String {
    val out = ByteArrayOutputStream()
    val buf = ByteArray(64 * 1024)
    while (true) {
        val n = input.read(buf)
        if (n < 0) return out.toString("UTF-8")
        out.write(buf, 0, n)
        if (out.size() > MAX_BACKUP_BYTES) throw IOException("too big for a backup")
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun Home(links: List<Link>, tonight: List<Link>, fetching: Int, actions: LinkActions, padding: PaddingValues) {
    var search by rememberSaveable { mutableStateOf("") }
    var picked by rememberSaveable { mutableStateOf<String?>(null) }
    var directions by remember { mutableStateOf(false) }
    var sheet by remember { mutableStateOf<Link?>(null) }
    var naming by remember { mutableStateOf<Link?>(null) }
    val saved = remember(links) { links.filter { !it.done } }
    // Biggest first; the ones needing a hand last.
    val groups = remember(saved) { saved.groupingBy { it.category }.eachCount().entries.sortedWith(compareBy({ it.key == UNSURE }, { -it.value })).map { it.key to it.value } }
    val words = search.trim().lowercase().split(' ').filter { it.isNotEmpty() }
    val chosen = picked?.takeIf { p -> groups.any { it.first == p } }
    val shown = remember(links, search, chosen) {
        (if (words.isEmpty()) saved else links).filter { link ->
            (chosen == null || link.category == chosen) &&
                "${link.title} ${link.description} ${link.category} ${link.site()} ${link.url}".lowercase().let { text -> words.all { it in text } }
        }
    }
    val list = rememberLazyListState()
    if (directions) ImportDirections(onDismiss = { directions = false })
    sheet?.let { LinkSheet(it, groups.map { g -> g.first }.filter { n -> n != UNSURE }, actions, onName = { naming = it }) { sheet = null } }
    naming?.let { link -> NewCategory({ naming = null }) { actions.move(link, it) } }

    LazyColumn(state = list, contentPadding = padding, modifier = Modifier.fillMaxSize()) {
        if (words.isEmpty()) item(key = "tonight") {
            Row(Modifier.padding(start = 20.dp, end = 8.dp, top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(if (saved.isEmpty()) R.string.app_name else R.string.tonight), style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                if (saved.isNotEmpty()) Text(if (tonight.isEmpty()) stringResource(R.string.all_done) else stringResource(R.string.left, tonight.size), color = Soft)
                IconButton(onClick = { directions = true }) { Icon(Icons.Default.Add, stringResource(R.string.import_whatsapp)) }
                Box {
                    var menu by remember { mutableStateOf(false) }
                    IconButton(onClick = { menu = true }) { Icon(Icons.Default.MoreVert, stringResource(R.string.more_options)) }
                    DropdownMenu(menu, { menu = false }, containerColor = Raised) {
                        if (links.isNotEmpty()) DropdownMenuItem({ Text(stringResource(R.string.back_up)) }, { menu = false; actions.backUp() })
                        DropdownMenuItem({ Text(stringResource(R.string.restore)) }, { menu = false; actions.restore() })
                    }
                }
            }
            when {
                saved.isEmpty() -> Column(Modifier.padding(20.dp)) {
                    Text(stringResource(R.string.empty), color = Soft)
                    Pill(stringResource(R.string.import_whatsapp), Paper, Ink, Modifier.padding(top = 16.dp)) { directions = true }
                    Pill(stringResource(R.string.restore), Raised, Paper, Modifier.padding(top = 8.dp), actions.restore)
                }
                tonight.isEmpty() -> Column(Modifier.padding(horizontal = 20.dp, vertical = 8.dp).fillMaxWidth().clip(RoundedCornerShape(24.dp)).background(Raised).padding(22.dp)) {
                    Text(stringResource(R.string.finished), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                    Text(stringResource(R.string.finished_more, saved.size), Modifier.padding(vertical = 8.dp), color = Soft)
                    Pill(stringResource(R.string.show_more), Paper, Ink, onClick = actions.more)
                }
                else -> LazyRow(contentPadding = PaddingValues(horizontal = 20.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    items(tonight, key = { it.id }) { Card(it, actions, Modifier.animateItem()) }
                }
            }
        }
        if (links.isNotEmpty()) stickyHeader(key = "find") {
            Column(Modifier.background(Ink)) {
                SearchField(search) { search = it }
                LazyRow(contentPadding = PaddingValues(horizontal = 20.dp, vertical = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    item(key = "all") { Chip(stringResource(R.string.all), saved.size, Paper, chosen == null) { picked = null } }
                    items(groups, key = { it.first }) { (name, count) -> Chip(name, count, colourOf(name), chosen == name) { picked = if (chosen == name) null else name } }
                }
            }
        }
        if (fetching > 0) item(key = "fetching") {
            Text(pluralStringResource(R.plurals.fetching, fetching, fetching), Modifier.padding(horizontal = 20.dp, vertical = 6.dp), color = Soft, style = MaterialTheme.typography.bodySmall)
        }
        items(shown, key = { "link ${it.id}" }) { LinkRow(it, actions.open) { sheet = it } }
        if (shown.isEmpty() && words.isNotEmpty()) item(key = "none") { Text(stringResource(R.string.nothing_found, search.trim()), Modifier.padding(24.dp), color = Soft) }
    }
}

@Composable
private fun Pill(text: String, colour: Color, ink: Color, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Button(onClick, modifier.heightIn(min = 48.dp), colors = ButtonDefaults.buttonColors(colour, ink), contentPadding = PaddingValues(horizontal = 18.dp)) { Text(text, fontWeight = FontWeight.SemiBold) }
}

/** One of tonight's links, in its category's colour. */
@Composable
private fun Card(link: Link, actions: LinkActions, modifier: Modifier) {
    Column(modifier.width(268.dp).height(316.dp).clip(RoundedCornerShape(26.dp)).background(colourOf(link.category)).padding(12.dp)) {
        Picture(link, Modifier.fillMaxWidth().weight(1f).clip(RoundedCornerShape(16.dp)), MaterialTheme.typography.titleMedium, 14.dp)
        Text(link.headline(), Modifier.padding(start = 4.dp, end = 4.dp, top = 10.dp), color = Ink, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis)
        Text("${link.category}, ${link.site()}", Modifier.padding(horizontal = 4.dp, vertical = 2.dp), color = Ink, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Row(Modifier.padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Pill(stringResource(R.string.open), Ink, Paper, Modifier.weight(1.4f)) { actions.open(link) }
            Pill(stringResource(R.string.done), Ink.copy(alpha = .14f), Ink, Modifier.weight(1f)) { actions.done(link) }
        }
    }
}

@Composable
private fun SearchField(text: String, onChange: (String) -> Unit) {
    TextField(
        text, onChange,
        Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, top = 8.dp),
        placeholder = { Text(stringResource(R.string.search)) },
        leadingIcon = { Icon(Icons.Default.Search, null) },
        trailingIcon = { if (text.isNotEmpty()) IconButton(onClick = { onChange("") }) { Icon(Icons.Default.Clear, stringResource(R.string.clear)) } },
        singleLine = true,
        shape = CircleShape,
        colors = TextFieldDefaults.colors(
            focusedContainerColor = Raised, unfocusedContainerColor = Raised, focusedIndicatorColor = Color.Transparent, unfocusedIndicatorColor = Color.Transparent,
            cursorColor = Paper, focusedPlaceholderColor = Soft, unfocusedPlaceholderColor = Soft, focusedLeadingIconColor = Soft, unfocusedLeadingIconColor = Soft,
        ),
    )
}

@Composable
private fun Chip(name: String, count: Int, colour: Color, selected: Boolean, onClick: () -> Unit) {
    FilterChip(
        selected, onClick, { Text("$name $count", fontWeight = FontWeight.Medium) },
        Modifier.height(40.dp), shape = CircleShape, border = null,
        colors = FilterChipDefaults.filterChipColors(containerColor = Raised, labelColor = colour, selectedContainerColor = colour, selectedLabelColor = Ink),
    )
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun LinkRow(link: Link, onOpen: (Link) -> Unit, onMore: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().combinedClickable(onClick = { onOpen(link) }, onLongClick = onMore).padding(start = 20.dp, end = 4.dp, top = 9.dp, bottom = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Picture(link, Modifier.size(68.dp).clip(RoundedCornerShape(16.dp)), MaterialTheme.typography.labelSmall, 7.dp)
        Column(Modifier.weight(1f).padding(start = 14.dp)) {
            Text(
                link.headline(), color = if (link.seen || link.done) Soft else Paper, style = MaterialTheme.typography.bodyLarge,
                fontWeight = if (link.seen || link.done) FontWeight.Normal else FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis,
            )
            Text(
                buildAnnotatedString {
                    withStyle(SpanStyle(colourOf(link.category), fontWeight = FontWeight.Medium)) { append(link.category) }
                    append(", ${link.site()}")
                    if (link.done) append(", ${stringResource(R.string.done_label)}")
                },
                color = Soft, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 3.dp),
            )
        }
        IconButton(onClick = onMore) { Icon(Icons.Default.MoreVert, stringResource(R.string.link_options), tint = Soft) }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun LinkSheet(link: Link, categories: List<String>, actions: LinkActions, onName: () -> Unit, onDismiss: () -> Unit) = AlertDialog(
    onDismissRequest = onDismiss,
    containerColor = Raised,
    title = { Text(stringResource(R.string.where), fontWeight = FontWeight.Bold) },
    text = {
        Column(Modifier.verticalScroll(rememberScrollState())) {
            Text(link.headline(), Modifier.padding(bottom = 14.dp), color = Soft, maxLines = 2, overflow = TextOverflow.Ellipsis)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Pill(stringResource(R.string.new_category), Ink, Paper) { onDismiss(); onName() }
                categories.filter { it != link.category }.forEach { name -> Pill(name, colourOf(name), Ink) { actions.move(link, name); onDismiss() } }
            }
        }
    },
    confirmButton = { Pill(stringResource(if (link.done) R.string.put_back else R.string.mark_done), Paper, Ink) { actions.done(link); onDismiss() } },
    dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
)

@Composable
private fun ImportDirections(onDismiss: () -> Unit) {
    val context = LocalContext.current
    val whatsApp = remember {
        listOf("com.whatsapp", "com.whatsapp.w4b").firstNotNullOfOrNull { context.packageManager.getLaunchIntentForPackage(it) }
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.import_whatsapp)) },
        text = { Text(stringResource(R.string.import_steps), Modifier.verticalScroll(rememberScrollState())) },
        confirmButton = {
            if (whatsApp != null) {
                TextButton(onClick = { onDismiss(); context.startActivity(whatsApp) }) { Text(stringResource(R.string.open_whatsapp)) }
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.close)) } },
    )
}

@Composable
private fun NewCategory(onDismiss: () -> Unit, onCreate: (String) -> Unit) {
    var name by remember { mutableStateOf("") }
    val clean = name.trim()
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.new_category)) },
        text = { TextField(name, { name = it.take(30) }, label = { Text(stringResource(R.string.category_name)) }, singleLine = true) },
        confirmButton = { TextButton(onClick = { onDismiss(); onCreate(clean) }, enabled = clean.isNotEmpty()) { Text(stringResource(R.string.create)) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}
