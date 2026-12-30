package linksorter.app

import android.app.Activity
import android.content.ClipData
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.widget.Toast
import androidx.core.content.IntentCompat
import linksorter.core.cleanUrl
import linksorter.core.dupeKey
import linksorter.core.extractUrl
import linksorter.core.fallbackTopic

/**
 * Share-sheet target. Saves the link straight away with a URL-only category (no network),
 * queues the preview fetch, and closes. Nothing here waits on the network.
 */
class ShareActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // A text file, not a link: an exported chat. Some phones won't say what type a file is, so then
        // it counts as one unless a link came with it. The read permission has to be passed on explicitly.
        val file = IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java)
        val isChat = file != null && (contentResolver.getType(file)?.startsWith("text/")
            ?: (extractUrl(intent.getCharSequenceExtra(Intent.EXTRA_TEXT)) == null))
        if (isChat) {
            startActivity(
                Intent(this, ImportActivity::class.java).putExtra(Intent.EXTRA_STREAM, file)
                    .apply { clipData = ClipData.newRawUri(null, file) }
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION),
            )
            finish()
            return
        }
        // getCharSequenceExtra: some apps share styled text, and getStringExtra returns null for it.
        val shared = intent?.getCharSequenceExtra(Intent.EXTRA_TEXT) ?: intent?.getStringExtra(Intent.EXTRA_SUBJECT)
        val url = extractUrl(shared)?.let(::cleanUrl)
        val key = url?.let(::dupeKey)
        val message = if (url == null || key == null) {
            R.string.no_link
        } else {
            val id = LinkStore.get(this).insert(url, key, fallbackTopic(url))
            if (id != null) FetchWorker.enqueue(this, id)
            DigestWorker.schedule(this)
            if (id != null) R.string.saved else R.string.already_saved
        }
        Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
        finish()
    }
}
