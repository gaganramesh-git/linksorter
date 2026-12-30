package linksorter.eval

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import linksorter.core.Category
import linksorter.core.Preview
import linksorter.core.Rules
import linksorter.core.classify
import linksorter.core.cleanUrl
import linksorter.core.dupeKey
import linksorter.core.extractUrl
import linksorter.core.parseHtml
import linksorter.core.parseOEmbed
import java.io.File
import java.security.MessageDigest
import java.time.Instant
import kotlin.random.Random
import kotlin.system.exitProcess

// Thresholds copied from GOAL.md. GOAL.md is hash-locked (G6), so these must match it.
private const val MIN_ACCURACY = 0.75
private const val MIN_CONFIDENT_PRECISION = 0.90
private const val MIN_RECALL = 0.50
private const val MAX_GAP = 0.10
private const val MAX_HOLDOUT_RUNS = 5
private const val HOLDOUT_LOG = "eval/holdout-runs.log"

private val results = linkedMapOf<String, Boolean>()

fun main(args: Array<String>) {
    val wantHoldout = "--holdout" in args
    if (!tamperCheck()) { println("G6 FAIL: a locked file changed. Stopping."); exitProcess(2) }
    results["G6 tamper check"] = true

    results["G1 URL handling"] = gateUrls()
    results["G2 preview parsing"] = gateFixtures()
    results["G4 robustness"] = gateFuzz()
    results["G5 rule hygiene"] = gateRules()

    val dev = score("dev", load("eval/data/dev/dev.jsonl"), showItems = true)
    results["G3 dev (must pass before holdout)"] = dev.passes()

    if (wantHoldout) {
        val runsSoFar = File(HOLDOUT_LOG).takeIf { it.exists() }?.readLines()?.count { it.isNotBlank() } ?: 0
        when {
            results.values.any { !it } -> println("\nHoldout NOT run: fix the failing gates on dev first.")
            runsSoFar >= MAX_HOLDOUT_RUNS -> println("\nHoldout NOT run: budget of $MAX_HOLDOUT_RUNS runs used up.")
            else -> {
                val hold = score("holdout", load("eval/data/holdout/holdout.jsonl"), showItems = false)
                val gap = dev.accuracy - hold.accuracy
                println("dev − holdout accuracy gap: ${"%.3f".format(gap)} (max $MAX_GAP)")
                results["G3 holdout classification"] = hold.passes() && gap <= MAX_GAP
                File(HOLDOUT_LOG).appendText(
                    "${Instant.now()} run=${runsSoFar + 1} acc=${"%.3f".format(hold.accuracy)} " +
                        "prec=${"%.3f".format(hold.confidentPrecision)} minRecall=${"%.3f".format(hold.minRecall)} " +
                        "gap=${"%.3f".format(gap)} pass=${results["G3 holdout classification"]}\n",
                )
            }
        }
    }

    println("\n==== GATES ====")
    results.forEach { (k, v) -> println("${if (v) "PASS" else "FAIL"}  $k") }
    if (!wantHoldout) println("(holdout not requested; run with --holdout once dev passes)")
    val goalReached = wantHoldout && results["G3 holdout classification"] == true && results.values.all { it }
    println(if (goalReached) "\nGOAL REACHED (G7 app build is checked by Gradle separately)" else "\nGOAL NOT REACHED")
    exitProcess(if (goalReached) 0 else 1)
}

// ---------- G1 ----------
private fun gateUrls(): Boolean {
    val cases = File("eval/data/url_cases.jsonl").readLines().filter { it.isNotBlank() }.map { Json.parseToJsonElement(it).jsonObject }
    var ok = 0
    for (c in cases) {
        val input = c.str("in")!!
        val extracted = extractUrl(input)
        val url = extracted?.let(::cleanUrl)
        val key = extracted?.let(::dupeKey)
        if (url == c.str("url") && key == c.str("key")) ok++
        else println("G1 miss: in=${input.take(80)} | got url=$url key=$key | want url=${c.str("url")} key=${c.str("key")}")
    }
    println("G1 URL handling: $ok/${cases.size}")
    return ok == cases.size
}

// ---------- G2 ----------
private fun gateFixtures(): Boolean {
    val dir = File("eval/data/fixtures")
    val cases = File(dir, "expect.jsonl").readLines().filter { it.isNotBlank() }.map { Json.parseToJsonElement(it).jsonObject }
    var ok = 0
    for (c in cases) {
        val raw = File(dir, c.str("file")!!).readText()
        val p = if (c.str("kind") == "oembed") parseOEmbed(raw) else parseHtml(raw)
        fun fits(actual: String?, want: String?) = if (want == null) actual == null else actual?.startsWith(want) == true
        val blocked = c["blocked"]!!.jsonPrimitive.content.toBoolean()
        if (fits(p.title, c.str("title")) && fits(p.description, c.str("description")) && p.blocked == blocked) ok++
        else println("G2 miss: ${c.str("file")} | got title=${p.title?.take(60)} desc=${p.description?.take(60)} blocked=${p.blocked}")
    }
    println("G2 preview parsing: $ok/${cases.size}")
    return ok == cases.size
}

// ---------- G4 ----------
private fun gateFuzz(): Boolean {
    val rnd = Random(42)
    val pieces = listOf(
        "", " ", "https://", "http://", "www.", "javascript:", "file:///", "x.com/", "?", "&", "#", "=", "%", "%%",
        "(", ")", "<", ">", "\"", "'", "😂", "🔥", "\u0000", "\n", "<meta property=\"og:title\" content=\"", "<html><head>",
        "{\"html\":", "\"author_name\":null", "}", "]", "utm_source=x", "a".repeat(5000), "/", "//", "..", "@", ":", "€",
    )
    var errors = 0
    repeat(2000) {
        val s = buildString { repeat(rnd.nextInt(0, 12)) { append(pieces[rnd.nextInt(pieces.size)]) } }
        try {
            extractUrl(s)?.let { cleanUrl(it); dupeKey(it) }
            cleanUrl(s); dupeKey(s)
            classify(s, parseHtml(s)); classify(s, parseOEmbed(s)); classify(s, Preview(s, s))
        } catch (e: Throwable) {
            if (errors++ < 5) println("G4 exception on input ${s.take(60).replace("\n", "\\n")}: $e")
        }
    }
    println("G4 robustness: $errors exceptions in 2000 inputs")
    return errors == 0 && gateHugeInputs()
}

// Hostile, very large inputs: each must finish fast and not throw (catches slow regexes and deep recursion).
private fun gateHugeInputs(): Boolean {
    val limitMs = 1_000
    val cases = listOf<Pair<String, () -> Unit>>(
        "shared text ending in 500k ')'" to { extractUrl("http://a.b/" + ")".repeat(500_000)) },
        "shared text ending in 500k '.'" to { extractUrl("http://a.b/" + ".".repeat(500_000)) },
        "description of 2M digits" to { classify("https://a.com/x", Preview("t", "1".repeat(2_000_000))) },
        "title of 'a - ' x 500k" to { classify("https://a.com/x", Preview("a - ".repeat(500_000), null)) },
        "URL path '/a' x 500k" to { classify("https://a.com" + "/a".repeat(500_000), null) },
        "HTML page of 2M chars" to { parseHtml("<title>" + "a - ".repeat(500_000) + "</title>") },
    )
    var ok = true
    for ((name, run) in cases) {
        val start = System.nanoTime()
        val error = runCatching(run).exceptionOrNull() // runCatching also catches StackOverflowError
        val ms = (System.nanoTime() - start) / 1_000_000
        if (error != null || ms > limitMs) {
            ok = false
            println("G4 huge-input FAIL: $name took $ms ms${error?.let { ", threw $it" } ?: ""}")
        }
    }
    println("G4 huge inputs: ${if (ok) "all ${cases.size} under $limitMs ms" else "FAILED"}")
    return ok
}

// ---------- G5 ----------
private fun gateRules(): Boolean {
    val words = Rules.keywords.values.flatten()
    val tooLong = words.filter { it.trim().split(Regex("\\s+")).size > 3 }
    val urlPatterns = (Rules.url + Rules.siteHints).map { it.path.pattern + " " + it.host }
    val badUrl = urlPatterns.filter { it.contains("://") || Regex("\\d{5,}").containsMatchIn(it) || it.contains("?") && it.contains("=") }
    println("G5 rule hygiene: ${words.size} keywords (max 300), ${tooLong.size} too long, ${badUrl.size} URL rules that look like full URLs")
    tooLong.forEach { println("  too long: $it") }
    badUrl.forEach { println("  full-URL-like: $it") }
    return words.size <= 300 && tooLong.isEmpty() && badUrl.isEmpty()
}

// ---------- G6 ----------
private fun tamperCheck(): Boolean = File("eval/MANIFEST.sha256").readLines().filter { it.isNotBlank() }.all { line ->
    val (hash, path) = line.trim().split(Regex("\\s+"), limit = 2)
    val actual = MessageDigest.getInstance("SHA-256").digest(File(path).readBytes()).joinToString("") { "%02x".format(it) }
    (actual == hash).also { if (!it) println("hash mismatch: $path") }
}

// ---------- G3 ----------
private class Item(val id: String, val sharedText: String, val preview: Preview?, val expect: Category, val title: String?)

private fun load(path: String) = File(path).readLines().filter { it.isNotBlank() }.map { line ->
    val o = Json.parseToJsonElement(line).jsonObject
    val failed = o.str("fetch_status") != "ok"
    Item(
        id = o.str("id")!!,
        sharedText = o.str("shared_text")!!,
        preview = if (failed) null else Preview(o.str("title"), o.str("description")),
        expect = Category.valueOf(o.str("expect")!!.uppercase()),
        title = o.str("title"),
    )
}

private class Score(val accuracy: Double, val confidentPrecision: Double, val minRecall: Double) {
    fun passes() = accuracy >= MIN_ACCURACY && confidentPrecision >= MIN_CONFIDENT_PRECISION && minRecall >= MIN_RECALL
}

private fun score(name: String, items: List<Item>, showItems: Boolean): Score {
    val pairs = items.map { item ->
        val url = extractUrl(item.sharedText)?.let(::cleanUrl)
        val got = if (url == null) Category.UNSURE else classify(url, item.preview)
        if (showItems && got != item.expect) println("  $name miss ${item.id}: want ${item.expect} got $got | ${item.title?.take(70)}")
        item.expect to got
    }
    val accuracy = pairs.count { it.first == it.second }.toDouble() / pairs.size
    val confident = pairs.filter { it.second != Category.UNSURE }
    val precision = if (confident.isEmpty()) 0.0 else confident.count { it.first == it.second }.toDouble() / confident.size
    val recalls = Category.entries.filter { it != Category.UNSURE }.mapNotNull { c ->
        val want = pairs.filter { it.first == c }
        if (want.isEmpty()) null else c to want.count { it.second == c }.toDouble() / want.size
    }
    val minRecall = recalls.minOfOrNull { it.second } ?: 0.0
    println("\n$name (${pairs.size} items): accuracy ${"%.3f".format(accuracy)}, confident precision ${"%.3f".format(precision)} " +
        "(${confident.size} confident), unsure rate ${"%.3f".format(1 - confident.size.toDouble() / pairs.size)}")
    println("  recall: " + recalls.joinToString { "${it.first.name.lowercase()} ${"%.2f".format(it.second)}" })
    println("  confusion (want → got: count): " + pairs.filter { it.first != it.second }.groupingBy { "${it.first.name.lowercase()}→${it.second.name.lowercase()}" }
        .eachCount().entries.sortedByDescending { it.value }.joinToString { "${it.key}: ${it.value}" })
    return Score(accuracy, precision, minRecall)
}

private fun JsonObject.str(k: String) = this[k]?.takeUnless { it is JsonNull }?.jsonPrimitive?.content
