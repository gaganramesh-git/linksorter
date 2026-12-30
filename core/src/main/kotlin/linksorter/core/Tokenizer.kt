package linksorter.core

import java.text.Normalizer

/** Splits text into the pieces the language model knows (SentencePiece unigram). [vocab] lines are "piece<TAB>score", in id order. */
class Tokenizer(vocab: Sequence<String>) {
    private val ids = HashMap<String, Int>(220_000)
    private val scores: FloatArray
    private val longest: Int

    init {
        val list = ArrayList<Float>(110_000)
        vocab.forEach { line ->
            val tab = line.lastIndexOf('\t')
            ids[line.substring(0, tab)] = list.size
            list.add(line.substring(tab + 1).toFloat())
        }
        scores = list.toFloatArray()
        longest = ids.keys.maxOf { it.length }
    }

    private val unknownScore = scores.drop(FIRST_PIECE).min() - 10f

    fun encode(text: String): LongArray {
        val clean = Normalizer.normalize(text, Normalizer.Form.NFKC).replace(CONTROL, "").replace(SPACES, " ").trim()
        val s = "▁" + clean.replace(' ', '▁')
        // Viterbi: the best-scoring way to cut the text up.
        val best = FloatArray(s.length + 1) { Float.NEGATIVE_INFINITY }.also { it[0] = 0f }
        val from = IntArray(s.length + 1)
        val piece = IntArray(s.length + 1)
        var i = 0
        while (i < s.length) {
            val step = Character.charCount(s.codePointAt(i))
            var known = false
            for (end in i + step..minOf(s.length, i + longest)) {
                val id = ids[s.substring(i, end)]?.takeIf { it >= FIRST_PIECE } ?: continue
                if (end == i + step) known = true
                if (best[i] + scores[id] > best[end]) { best[end] = best[i] + scores[id]; from[end] = i; piece[end] = id }
            }
            if (!known && best[i] + unknownScore > best[i + step]) { best[i + step] = best[i] + unknownScore; from[i + step] = i; piece[i + step] = UNKNOWN }
            i += step
        }
        val out = ArrayDeque<Long>()
        var end = s.length
        while (end > 0) {
            // a run of unknown characters counts as one
            if (piece[end] != UNKNOWN || out.firstOrNull() != UNKNOWN.toLong()) out.addFirst(piece[end].toLong())
            end = from[end]
        }
        return longArrayOf(START, *out.take(MAX_TOKENS - 2).toLongArray(), END)
    }

    private companion object {
        const val START = 0L
        const val END = 2L
        const val UNKNOWN = 3
        const val FIRST_PIECE = 4
        const val MAX_TOKENS = 96
        val CONTROL = Regex("[\\p{Cc}&&[^\\n\\t\\r]]")
        val SPACES = Regex("[\\s\\p{Z}]+")
    }
}
