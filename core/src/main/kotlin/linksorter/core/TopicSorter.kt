package linksorter.core

import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

const val UNSURE = "Unsure"
private const val SHOPPING = "Shopping deals"

/** A post to sort: its words, what the model made of them, and the category the user gave it, if any. */
class Post(val url: String, val text: String, val meaning: FloatArray?, val chosen: String? = null)

/**
 * Sorts posts by meaning, in any language the model knows. A topic only becomes a category when a post
 * lands in it, and any category the user makes up is learned from the links they put there.
 * [phraseTopics] and [phraseMeanings] describe the topics; [words] are giveaway words ("biryani", "ಜಮೀನು").
 */
class TopicSorter(phraseTopics: List<String>, private val phraseMeanings: List<FloatArray>, words: Map<String, List<String>>) {
    private val topics = phraseTopics.distinct()
    private val phrasesOf = topics.map { t -> phraseTopics.indices.filter { phraseTopics[it] == t }.toIntArray() }
    private val centre = mean(phraseMeanings)
    private val phrases = phraseMeanings.map { it.minus(centre) }
    private val topicsOfWord = HashMap<String, MutableSet<Int>>()
    private val wordOfStem = HashMap<String, String>()

    init {
        for ((topic, list) in words) for (w in list) topicsOfWord.getOrPut(w.replace(JOINERS, "")) { sortedSetOf() }.add(topics.indexOf(topic))
        // Kannada and Hindi change the end of a word, so also know each long word without its last letters.
        for (w in topicsOfWord.keys.sorted()) if (w.length >= 5 && w.any { it.code > 127 }) wordOfStem.putIfAbsent(w.take(max(4, w.length - 2)), w)
    }

    /** The category of each post, in order. Pass all of a user's posts together: each is judged against the rest. */
    fun sort(posts: List<Post>, all: List<Post> = posts): List<String> {
        val known = all.mapNotNull { it.meaning }
        val mean = FloatArray(centre.size) { d -> (known.fold(0f) { sum, v -> sum + v[d] } + WARM_UP * centre[d]) / (known.size + WARM_UP) }
        val examples = all.filter { it.chosen != null && it.chosen != UNSURE && it.meaning != null }.map { it.chosen!! to it.meaning!!.minus(mean) }
        return posts.map { it.chosen ?: certainTopic(it.url) ?: byMeaning(it, mean, examples) ?: fallbackTopic(it.url, it.text.takeIf { _ -> it.meaning == null }) }
    }

    private fun byMeaning(post: Post, mean: FloatArray, examples: List<Pair<String, FloatArray>>): String? {
        val v = post.meaning?.minus(mean) ?: return null
        val hits = hits(post.text)
        val sims = FloatArray(phrases.size) { v dot phrases[it] }
        val scores = HashMap<String, Float>()
        val saysNothing = hits.all { it == 0f } && WORD.findAll(post.text).count { it.value.length > 2 } < 4
        topics.forEachIndexed { t, name ->
            var score = phrasesOf[t].map { sims[it] }.sortedDescending().take(3).average().toFloat() + .1f * min(hits[t], 2.5f)
            if (name == SHOPPING) score -= .1f // a price isn't a subject: only wins when nothing else fits
            scores[name] = if (saysNothing) score / 2 else score // a name or two words says nothing
        }
        for ((name, example) in examples) {
            val alike = v dot example
            if (alike >= ALIKE && alike < .999f) scores[name] = max(scores[name] ?: 0f, alike + .1f)
        }
        return scores.maxByOrNull { it.value }?.takeIf { it.value >= SURE }?.key
    }

    /** How strongly each topic's giveaway words appear; a word shared by two topics counts half for each. */
    private fun hits(text: String): FloatArray {
        val hits = FloatArray(topics.size)
        val found = WORD.findAll(text.lowercase().replace(JOINERS, "")).map { it.value }.toSet().mapNotNull(::lookUp).toSet()
        for (w in found) topicsOfWord.getValue(w).let { ts -> ts.forEach { hits[it] += 1f / ts.size } }
        return hits
    }

    private fun lookUp(word: String): String? {
        if (word in topicsOfWord) return word
        val ascii = word.all { it.code < 128 }
        for (n in word.length - 1 downTo if (ascii) 3 else 4) {
            val start = word.take(n)
            if (start in topicsOfWord && (!ascii || word.drop(n) in PLURALS)) return start
        }
        if (!ascii && word.length >= 5) for (n in word.length downTo 4) wordOfStem[word.take(n)]?.let { return it }
        return null
    }

    private fun FloatArray.minus(m: FloatArray) = FloatArray(size) { this[it] - m[it] }.also { a ->
        val length = sqrt(a dot a).coerceAtLeast(1e-9f)
        for (i in a.indices) a[i] /= length
    }

    private companion object {
        const val WARM_UP = 50 // until a user has many links, lean on the topics' own average
        const val SURE = .2f
        const val ALIKE = .5f
        val PLURALS = setOf("s", "es", "ing")
        val WORD = Regex("\\p{L}[\\p{L}\\p{M}\\p{N}_]*")
        val JOINERS = Regex("[\u200c\u200d]")

        fun mean(vs: List<FloatArray>) = FloatArray(vs[0].size) { d -> vs.fold(0f) { s, v -> s + v[d] } / vs.size }
        infix fun FloatArray.dot(b: FloatArray): Float { var s = 0f; for (i in indices) s += this[i] * b[i]; return s }
    }
}

// "#reels #viral #fyp", phone numbers and view counts say nothing about a post.
private val NOISE = Regex(
    """(?i)https?://\S+|#?[\p{L}\p{N}_]*(viral|reel|trend|fyp|foryou|explore|shorts|instagram|facebook|follow|subscribe)[\p{L}\p{N}_]*|\+?\d[\d\s-]{7,20}\d|\bon Threads\b|[\d.,]{1,12}[KM]? (views|likes|reactions)""",
)
private val FACEBOOK_TITLE = Regex("""(\s+\|\s+[^|]*)?\|\s*Facebook$|on Reels \| Facebook""")

/** The part of a page's title and description that says what it is about. */
fun postText(title: String?, description: String?): String {
    val t = title.orEmpty().take(500).replace(FACEBOOK_TITLE, "")
    val d = description.orEmpty().take(1_000)
    val both = if (d.startsWith(t.take(25))) d else "$t . $d"
    return both.replace(NOISE, " ").replace(Regex("[#_|•·:]+"), " ").replace(Regex("\\s+"), " ").trim().take(400)
}

/** Addresses that settle it by themselves: a LinkedIn job, someone's profile. */
private fun certainTopic(url: String): String? =
    hostOf(url)?.let { Rules.certain(it, pathOf(url)) }?.takeIf { it == Category.JOBS || it == Category.PEOPLE }?.topic

/** What the older word rules make of a link the model can't place, or hasn't seen yet. */
fun fallbackTopic(url: String, text: String? = null): String = classify(url, text?.ifBlank { null }?.let { Preview(null, it) }).topic

/** The name a user sees for one of the word rules' categories. */
val Category.topic: String
    get() = when (this) {
        Category.JOBS -> "Jobs"
        Category.PEOPLE -> "People"
        Category.SHOPPING -> SHOPPING
        Category.LEARNING -> "Learning"
        Category.TECH -> "AI & software"
        Category.NEWS -> "News"
        Category.ENTERTAINMENT -> "Movies & TV"
        Category.UNSURE -> UNSURE
    }
