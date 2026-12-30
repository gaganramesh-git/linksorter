package linksorter.app

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import linksorter.core.cleanUrl
import java.io.IOException
import java.time.Duration
import java.time.LocalDateTime
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

private val online = Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()

/** Reads one link's preview and re-sorts it. False if the site refused us (login wall, bot check, rate limit). */
private fun LinkStore.fetchAndSave(link: Link, topics: Topics?, pictures: Pictures): Boolean {
    val page = Fetcher.fetch(link.url)
    val gone = page.status == 404 || page.status == 410
    val preview = page.preview.takeUnless { it.blocked || gone || page.status >= 500 } // never show "Login" or "Bad Gateway" as a title
    val settled = preview != null || gone
    // Short links (amzn.to, lnkd.in) only say what they are after the redirect.
    val url = cleanUrl(page.url) ?: link.url
    val (category, meaning) = if (preview == null || topics == null) Topics.fallback(url, preview?.title, preview?.description) to null
    else topics.sort(url, preview.title, preview.description)
    if (preview != null) pictures.fetch(link.id, preview.image) // first, so the picture is there when the screen shows the title
    saveFetch(link.id, preview?.title, preview?.description, category, settled, meaning)
    if (preview != null) setPictured(link.id)
    return settled
}

/** Fetches a just-shared link's preview when the network is available. */
class FetchWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        val store = LinkStore.get(applicationContext)
        val link = store.get(inputData.getLong(KEY_ID, -1)) ?: return@withContext Result.success()
        try {
            val topics = Topics.get(applicationContext)
            store.fetchAndSave(link, topics, Pictures(applicationContext))
            topics?.sortAll(store)
            Result.success()
        } catch (e: IOException) {
            if (runAttemptCount < 3) Result.retry() else Result.success() // keep the URL-only category
        } catch (e: IllegalArgumentException) {
            Result.success() // malformed URL: keep the URL-only category
        }
    }

    companion object {
        private const val KEY_ID = "id"

        fun enqueue(context: Context, id: Long) {
            val request = OneTimeWorkRequestBuilder<FetchWorker>()
                .setInputData(workDataOf(KEY_ID to id))
                .setConstraints(online)
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
                .build()
            WorkManager.getInstance(context).enqueue(request)
        }
    }
}

private const val AT_ONCE = 8
private const val AT_ONCE_PER_SITE = 6 // most imports come from one site, so a low limit here is the whole wait
private const val REFUSALS_TO_PAUSE = 20 // private posts also refuse us, and several in a row is normal

/**
 * Fetches many links at once, a few per site, in mixed order so private posts saved together don't look like
 * a block. A site that refuses us [REFUSALS_TO_PAUSE] times in a row is left alone for this round while the
 * others carry on. [fetch] returns false when refused.
 */
internal suspend fun fetchAll(links: List<Link>, fetch: (Link) -> Boolean) = coroutineScope {
    val slots = Semaphore(AT_ONCE)
    links.groupBy { it.url.substringAfter("://").substringBefore('/').lowercase() }.values.forEach { site ->
        val queue = ConcurrentLinkedQueue(site.shuffled())
        val refusals = AtomicInteger()
        repeat(AT_ONCE_PER_SITE) {
            launch(Dispatchers.IO) {
                while (refusals.get() < REFUSALS_TO_PAUSE) {
                    ensureActive()
                    val link = queue.poll() ?: break
                    if (slots.withPermit { fetch(link) }) refusals.set(0) else refusals.incrementAndGet()
                }
            }
        }
    }
}

/** Works through every imported link still waiting for a preview. The database is the queue, so it resumes after a stop. */
class QueueWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        val store = LinkStore.get(applicationContext)
        val topics = Topics.get(applicationContext)
        topics?.sortAll(store)
        fetchAll(store.waiting()) { link ->
            try {
                store.fetchAndSave(link, topics, Pictures(applicationContext))
            } catch (e: IOException) {
                store.saveFetch(link.id, null, null, link.category, settled = false)
                false
            } catch (e: IllegalArgumentException) { // malformed URL
                store.saveFetch(link.id, null, null, link.category, settled = true)
                true
            }
        }
        topics?.sortAll(store) // each link was judged against the few before it; now judge them all together
        val pictures = Pictures(applicationContext)
        fetchAll(store.unpictured()) { link ->
            try {
                val page = Fetcher.fetch(link.url)
                if (page.preview.blocked) false else true.also { pictures.fetch(link.id, page.preview.image); store.setPictured(link.id) }
            } catch (e: IOException) { false }
        }
        // Paused sites get another go later, further apart each time, until each link has had its tries.
        if (store.waiting().isEmpty() || runAttemptCount >= 10) Result.success() else Result.retry()
    }

    companion object {
        const val NAME = "import"

        fun enqueue(context: Context) {
            val request = OneTimeWorkRequestBuilder<QueueWorker>()
                .setConstraints(online)
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 15, TimeUnit.MINUTES)
                .build()
            WorkManager.getInstance(context).enqueueUniqueWork(NAME, ExistingWorkPolicy.REPLACE, request)
        }
    }
}

/** Once a day, shows up to 3 links you haven't opened yet. */
class DigestWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        val ctx = applicationContext
        val store = LinkStore.get(ctx)
        val waiting = store.digest()
        if (waiting.isEmpty() || !canNotify(ctx)) return@withContext Result.success()

        val manager = ctx.getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL, ctx.getString(R.string.digest_channel), NotificationManager.IMPORTANCE_DEFAULT),
        )
        val open = PendingIntent.getActivity(
            ctx, 0, Intent(ctx, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val style = NotificationCompat.InboxStyle()
        waiting.forEach { style.addLine("${it.category} · ${it.title ?: it.url}") }
        val notification = NotificationCompat.Builder(ctx, CHANNEL)
            .setSmallIcon(R.drawable.ic_notify)
            .setContentTitle(ctx.resources.getQuantityString(R.plurals.digest_title, waiting.size, waiting.size))
            .setContentText(waiting.first().title ?: waiting.first().url)
            .setStyle(style)
            .setContentIntent(open)
            .setAutoCancel(true)
            .build()
        try {
            NotificationManagerCompat.from(ctx).notify(NOTIFICATION_ID, notification)
            store.markShown(waiting)
        } catch (e: SecurityException) {
            // permission revoked between the check and the call; skip today's digest
        }
        Result.success()
    }

    companion object {
        private const val CHANNEL = "digest"
        private const val NOTIFICATION_ID = 1
        private const val DIGEST_HOUR = 20 // 8 pm local time

        fun canNotify(ctx: Context) = Build.VERSION.SDK_INT < 33 ||
            ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

        /** Safe to call often: keeps the existing schedule if there is one. */
        fun schedule(context: Context) {
            val now = LocalDateTime.now()
            var next = now.withHour(DIGEST_HOUR).withMinute(0).withSecond(0)
            if (!next.isAfter(now)) next = next.plusDays(1)
            val request = PeriodicWorkRequestBuilder<DigestWorker>(1, TimeUnit.DAYS)
                .setInitialDelay(Duration.between(now, next).toMinutes(), TimeUnit.MINUTES)
                .build()
            WorkManager.getInstance(context).enqueueUniquePeriodicWork("digest", ExistingPeriodicWorkPolicy.KEEP, request)
        }
    }
}
