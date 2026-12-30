package linksorter.app

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import linksorter.core.Category
import linksorter.core.ChatLink
import linksorter.core.Post
import linksorter.core.UNSURE
import linksorter.core.dupeKey
import linksorter.core.postText
import linksorter.core.topic
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.time.ZoneId

data class Link(
    val id: Long,
    val url: String,
    val title: String?,
    val description: String?,
    val category: String,
    val seen: Boolean,
    val createdAt: Long,
    /** Its preview hasn't been read yet and is still worth trying. */
    val waiting: Boolean,
    /** It has been in a digest. */
    val shown: Boolean,
    val done: Boolean,
    /** Its picture has been looked for. Part of the link so the screen redraws when it arrives. */
    val pictured: Boolean = false,
)

private const val VERSION = 5
private const val MAX_TRIES = 3

// What a backup holds. Pictures and vec are left out: the app makes them again.
private val BACKUP_TEXTS = listOf("url", "title", "description", "category")
private val BACKUP_NUMBERS = listOf("fetched", "seen", "created_at", "done", "user_set", "imported", "tries", "last_shown")

/** All saved links. Plain SQLite: one table, no ORM. A null [name] keeps it in memory, for tests. */
class LinkStore internal constructor(context: Context, name: String? = "links.db") : SQLiteOpenHelper(context, name, null, VERSION) {

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """CREATE TABLE links (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                dupe_key TEXT NOT NULL UNIQUE,
                url TEXT NOT NULL,
                title TEXT,
                description TEXT,
                category TEXT NOT NULL,
                fetched INTEGER NOT NULL DEFAULT 0,
                seen INTEGER NOT NULL DEFAULT 0,
                created_at INTEGER NOT NULL
            )""",
        )
        onUpgrade(db, 1, VERSION)
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        if (oldVersion < 2) {
            // done: hidden from the list and digest. user_set: the user picked the category, so
            // background fetches must not overwrite it (and these rows are labelled examples for evals).
            db.execSQL("ALTER TABLE links ADD COLUMN done INTEGER NOT NULL DEFAULT 0")
            db.execSQL("ALTER TABLE links ADD COLUMN user_set INTEGER NOT NULL DEFAULT 0")
        }
        if (oldVersion < 3) {
            // imported: came from a chat export. tries: preview fetches so far. last_shown: when the digest last listed it.
            db.execSQL("ALTER TABLE links ADD COLUMN imported INTEGER NOT NULL DEFAULT 0")
            db.execSQL("ALTER TABLE links ADD COLUMN tries INTEGER NOT NULL DEFAULT 0")
            db.execSQL("ALTER TABLE links ADD COLUMN last_shown INTEGER NOT NULL DEFAULT 0")
        }
        if (oldVersion < 4) {
            // vec: what the post means, as 384 numbers. Categories stop being a fixed list and become any name.
            db.execSQL("ALTER TABLE links ADD COLUMN vec BLOB")
            Category.entries.forEach { db.execSQL("UPDATE links SET category = ? WHERE category = ?", arrayOf(it.topic, it.name)) }
        }
        if (oldVersion < 5) db.execSQL("ALTER TABLE links ADD COLUMN pictured INTEGER NOT NULL DEFAULT 0")
    }

    /** Every link, done ones included: search still finds those. */
    fun everything(): List<Link> = query("1")

    /** Links that were read before the app kept pictures. */
    fun unpictured(): List<Link> = query("fetched = 1 AND pictured = 0 AND done = 0 AND title IS NOT NULL")

    fun setPictured(id: Long) {
        writableDatabase.update("links", ContentValues().apply { put("pictured", 1) }, "id = ?", arrayOf(id.toString()))
        changed()
    }

    /** The links last picked for the user (by the 8 pm digest or on opening the app) that they haven't dealt with; null if that was a while ago. */
    fun tonight(now: Long = System.currentTimeMillis()): List<Link>? {
        val last = readableDatabase.rawQuery("SELECT MAX(last_shown) FROM links", null).use { it.moveToFirst(); it.getLong(0) }
        return if (last < now - 20 * 60 * 60 * 1000L) null else query("last_shown = $last AND seen = 0 AND done = 0")
    }

    /** Saves a link. Returns its id, or null if the same link was already saved. */
    fun insert(url: String, dupeKey: String, category: String): Long? =
        insertRow(url, dupeKey, category, System.currentTimeMillis(), imported = false)?.also { changed() }

    /** Saves a whole chat import, all or nothing, and returns the links that were new. */
    fun insertAll(links: List<ChatLink>): List<ChatLink> {
        val db = writableDatabase
        db.beginTransaction()
        val added = try {
            links.filter { link ->
                val sentAt = link.sentAt?.atZone(ZoneId.systemDefault())?.toInstant()?.toEpochMilli()
                insertRow(link.url, link.key, link.category.topic, sentAt ?: System.currentTimeMillis(), imported = true) != null
            }.also { db.setTransactionSuccessful() }
        } finally {
            db.endTransaction()
        }
        changed()
        return added
    }

    /** Every link as JSON, for a file the user keeps. */
    fun backup(): String {
        val links = JSONArray()
        readableDatabase.query("links", (BACKUP_TEXTS + BACKUP_NUMBERS).toTypedArray(), null, null, null, null, "id").use { c ->
            while (c.moveToNext()) {
                val link = JSONObject()
                BACKUP_TEXTS.forEachIndexed { i, name -> link.put(name, c.getString(i)) } // a null is simply left out
                BACKUP_NUMBERS.forEachIndexed { i, name -> link.put(name, c.getLong(BACKUP_TEXTS.size + i)) }
                links.put(link)
            }
        }
        return JSONObject().put("app", "linksorter").put("version", 1).put("links", links).toString()
    }

    /**
     * Adds the links of a [backup], all or nothing, and returns how many were new. Links already here stay as they are.
     * The file may have been edited by anyone, so every value is checked. Throws JSONException if it isn't a backup.
     */
    fun restore(json: String): Int {
        val file = JSONObject(json)
        if (file.optString("app") != "linksorter") throw JSONException("not a Link Sorter backup")
        if (file.getInt("version") != 1) throw JSONException("made by a newer version")
        val links = file.getJSONArray("links")
        val now = System.currentTimeMillis()
        val rows = (0 until links.length()).mapNotNull { i ->
            val link = links.getJSONObject(i)
            val url = link.getString("url")
            ContentValues().apply {
                put("dupe_key", dupeKey(url) ?: return@mapNotNull null) // null unless it is a normal web address
                put("url", url)
                for (name in listOf("title", "description")) if (!link.isNull(name)) put(name, link.getString(name).take(10_000))
                put("category", link.optString("category").trim().take(100).ifEmpty { UNSURE })
                for (name in listOf("fetched", "seen", "done", "user_set", "imported")) put(name, if (link.optLong(name) == 1L) 1 else 0)
                put("tries", link.optInt("tries").coerceIn(0, MAX_TRIES))
                put("created_at", link.optLong("created_at", now).coerceIn(0, now))
                put("last_shown", link.optLong("last_shown").coerceIn(0, now))
            }
        }
        val db = writableDatabase
        db.beginTransaction()
        val added = try {
            rows.count { db.insertWithOnConflict("links", null, it, SQLiteDatabase.CONFLICT_IGNORE) != -1L }.also { db.setTransactionSuccessful() }
        } finally {
            db.endTransaction()
        }
        changed()
        return added
    }

    private fun insertRow(url: String, dupeKey: String, category: String, createdAt: Long, imported: Boolean): Long? {
        val values = ContentValues().apply {
            put("dupe_key", dupeKey)
            put("url", url)
            put("category", category)
            put("created_at", createdAt)
            put("imported", if (imported) 1 else 0)
        }
        return writableDatabase.insertWithOnConflict("links", null, values, SQLiteDatabase.CONFLICT_IGNORE).takeIf { it != -1L }
    }

    /** Called after any write (from any thread), so an open screen can refresh. */
    @Volatile var onChange: (() -> Unit)? = null

    private fun changed() = onChange?.invoke()

    fun get(id: Long): Link? = query("id = ?", arrayOf(id.toString())).firstOrNull()

    /** Links still to deal with (not marked done). */
    fun all(): List<Link> = query("done = 0")

    /** Links whose preview still has to be read; the ones we couldn't sort come first. */
    fun waiting(): List<Link> =
        query("done = 0 AND fetched = 0 AND tries < $MAX_TRIES", order = "category = '$UNSURE' DESC, created_at DESC")

    /** The duplicate keys of every link ever saved, done ones included. */
    fun keys(): Set<String> = readableDatabase.rawQuery("SELECT dupe_key FROM links", null).use { c ->
        buildSet { while (c.moveToNext()) add(c.getString(0)) }
    }

    /**
     * Up to 3 unopened links: 2 saved here and 1 imported, topped up from either. Links never shown
     * go first, then the ones shown longest ago, so ignoring the digest brings different links the next day.
     */
    fun digest(): List<Link> {
        val (fresh, old) = listOf(0, 1).map { query("seen = 0 AND done = 0 AND imported = $it", order = "last_shown, created_at DESC", limit = 3) }
        return (fresh.take(2) + old.take(1) + fresh + old).distinctBy { it.id }.sortedBy { it.shown }.take(3)
    }

    fun markShown(links: List<Link>) {
        val values = ContentValues().apply { put("last_shown", System.currentTimeMillis()) }
        links.forEach { writableDatabase.update("links", values, "id = ?", arrayOf(it.id.toString())) }
        changed()
    }

    /**
     * Stores what a fetch found. [settled] is false when the site refused us and it is worth trying again.
     * The category stays as it is if the user picked it, or if the page told us nothing.
     */
    fun saveFetch(id: Long, title: String?, description: String?, category: String, settled: Boolean, meaning: FloatArray? = null) {
        writableDatabase.execSQL(
            """UPDATE links SET title = COALESCE(?, title), description = COALESCE(?, description),
               fetched = ?, tries = tries + 1, vec = COALESCE(?, vec),
               category = CASE WHEN user_set = 1 OR ? = '$UNSURE' THEN category ELSE ? END
               WHERE id = ?""",
            arrayOf(title, description, if (settled) 1 else 0, meaning?.toBytes(), category, category, id),
        )
        changed()
    }

    /** Links whose page was read but not yet understood by the model. */
    fun unread(): List<Link> = query("vec IS NULL AND (title IS NOT NULL OR description IS NOT NULL)")

    fun setMeaning(id: Long, meaning: FloatArray) {
        writableDatabase.update("links", ContentValues().apply { put("vec", meaning.toBytes()) }, "id = ?", arrayOf(id.toString()))
    }

    /** Every understood link with its id, ready to sort. */
    fun posts(): List<Pair<Long, Post>> =
        readableDatabase.rawQuery("SELECT id, url, title, description, vec, category, user_set FROM links WHERE vec IS NOT NULL", null).use { c ->
            buildList {
                while (c.moveToNext()) {
                    add(c.getLong(0) to Post(c.getString(1), postText(c.getString(2), c.getString(3)), c.getBlob(4).toFloats(), c.getString(5).takeIf { _ -> c.getInt(6) == 1 }))
                }
            }
        }

    /** New categories from the sorter. A link the user moved meanwhile keeps the user's choice. */
    fun setCategories(categories: Map<Long, String>) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            categories.forEach { (id, category) -> db.execSQL("UPDATE links SET category = ? WHERE id = ? AND user_set = 0", arrayOf(category, id)) }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        changed()
    }

    /** The user moved a link to another category. */
    fun setCategory(id: Long, category: String) {
        val values = ContentValues().apply {
            put("category", category)
            put("user_set", 1)
        }
        writableDatabase.update("links", values, "id = ?", arrayOf(id.toString()))
        changed()
    }

    fun setDone(id: Long, done: Boolean) {
        writableDatabase.update("links", ContentValues().apply { put("done", if (done) 1 else 0) }, "id = ?", arrayOf(id.toString()))
        changed()
    }

    fun markSeen(id: Long) {
        writableDatabase.update("links", ContentValues().apply { put("seen", 1) }, "id = ?", arrayOf(id.toString()))
        changed()
    }

    private fun query(where: String, args: Array<String>? = null, order: String = "created_at DESC", limit: Int? = null): List<Link> =
        readableDatabase.query("links", null, where, args, null, null, order, limit?.toString()).use { c ->
            buildList {
                while (c.moveToNext()) {
                    add(
                        Link(
                            id = c.getLong(c.getColumnIndexOrThrow("id")),
                            url = c.getString(c.getColumnIndexOrThrow("url")),
                            title = c.getString(c.getColumnIndexOrThrow("title")),
                            description = c.getString(c.getColumnIndexOrThrow("description")),
                            category = c.getString(c.getColumnIndexOrThrow("category")),
                            seen = c.getInt(c.getColumnIndexOrThrow("seen")) == 1,
                            createdAt = c.getLong(c.getColumnIndexOrThrow("created_at")),
                            waiting = c.getInt(c.getColumnIndexOrThrow("fetched")) == 0 &&
                                c.getInt(c.getColumnIndexOrThrow("tries")) < MAX_TRIES,
                            shown = c.getLong(c.getColumnIndexOrThrow("last_shown")) > 0,
                            done = c.getInt(c.getColumnIndexOrThrow("done")) == 1,
                            pictured = c.getInt(c.getColumnIndexOrThrow("pictured")) == 1,
                        ),
                    )
                }
            }
        }

    companion object {
        @Volatile private var instance: LinkStore? = null
        fun get(context: Context) = instance ?: synchronized(this) {
            instance ?: LinkStore(context.applicationContext).also { instance = it }
        }
    }
}

private fun FloatArray.toBytes() = ByteBuffer.allocate(size * 4).order(ByteOrder.LITTLE_ENDIAN).also { it.asFloatBuffer().put(this) }.array()
private fun ByteArray.toFloats() = FloatArray(size / 4).also { ByteBuffer.wrap(this).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer().get(it) }
