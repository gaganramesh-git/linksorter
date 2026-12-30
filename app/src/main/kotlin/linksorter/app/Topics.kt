package linksorter.app

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.content.Context
import android.util.Log
import linksorter.core.Post
import linksorter.core.Tokenizer
import linksorter.core.TopicSorter
import linksorter.core.fallbackTopic
import linksorter.core.postText
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.LongBuffer
import java.nio.channels.FileChannel
import kotlin.math.sqrt

/** Understands and sorts posts, entirely on the phone. [open] reads one of the files made by tools/build_model.py. */
class Topics internal constructor(model: ByteBuffer, open: (String) -> InputStream) {
    private val env = OrtEnvironment.getEnvironment()
    private val session = env.createSession(model, OrtSession.SessionOptions().apply { setIntraOpNumThreads(2) })
    private val tokenizer = open("vocab.tsv").bufferedReader().useLines(::Tokenizer)
    private val sorter = run {
        val names = open("topics.txt").bufferedReader().readLines()
        val numbers = ByteBuffer.wrap(open("topics.bin").use { it.readBytes() }).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer()
        val size = numbers.remaining() / names.size
        val meanings = names.map { FloatArray(size).also(numbers::get) }
        val words = open("words.tsv").bufferedReader().readLines().associate { it.substringBefore('\t') to it.substringAfter('\t').split(' ') }
        TopicSorter(names, meanings, words)
    }
    @Volatile private var known: List<Post> = emptyList()

    /** What a text means, as numbers: similar posts get similar numbers whatever the language. */
    @Synchronized fun meaning(text: String): FloatArray {
        val ids = tokenizer.encode("query: $text")
        val shape = longArrayOf(1, ids.size.toLong())
        val inputs = session.inputNames.associateWith { name ->
            val values = when (name) { "input_ids" -> ids; "attention_mask" -> LongArray(ids.size) { 1 }; else -> LongArray(ids.size) }
            OnnxTensor.createTensor(env, LongBuffer.wrap(values), shape)
        }
        try {
            session.run(inputs).use { result ->
                @Suppress("UNCHECKED_CAST") val words = (result[0].value as Array<Array<FloatArray>>)[0]
                val sum = FloatArray(words[0].size)
                for (w in words) for (i in sum.indices) sum[i] += w[i]
                val length = sqrt(sum.fold(0f) { s, x -> s + x * x })
                return FloatArray(sum.size) { sum[it] / length }
            }
        } finally {
            inputs.values.forEach { it.close() }
        }
    }

    /** Sorts one freshly read link against the links already saved. */
    fun sort(url: String, title: String?, description: String?): Pair<String, FloatArray> {
        val text = postText(title, description)
        val post = Post(url, text, meaning(text))
        return sorter.sort(listOf(post), known + post).single() to post.meaning!!
    }

    /** Re-sorts every link, reading the meaning of any that hasn't been read. Links the user moved stay put and teach the rest. */
    @Synchronized fun sortAll(store: LinkStore) {
        store.unread().forEach { store.setMeaning(it.id, meaning(postText(it.title, it.description))) }
        val posts = store.posts()
        known = posts.map { it.second }
        store.setCategories(posts.map { it.first }.zip(sorter.sort(known)).toMap())
    }

    internal fun sorterForTest() = sorter

    companion object {
        private val instance = arrayOfNulls<Topics>(1)
        private var broken = false

        /** Null if the model can't run on this phone; links then keep the simpler word-based category. */
        fun get(context: Context): Topics? = synchronized(instance) {
            if (instance[0] == null && !broken) {
                try {
                    val assets = context.applicationContext.assets
                    val model = assets.openFd("model.onnx").use { fd ->
                        fd.createInputStream().channel.use { it.map(FileChannel.MapMode.READ_ONLY, fd.startOffset, fd.length) }
                    }
                    instance[0] = Topics(model, assets::open)
                } catch (e: Exception) {
                    broken = true; Log.w("Topics", "falling back to word rules", e)
                } catch (e: UnsatisfiedLinkError) {
                    broken = true; Log.w("Topics", "falling back to word rules", e)
                }
            }
            instance[0]
        }

        fun fallback(url: String, title: String?, description: String?) = fallbackTopic(url, postText(title, description))
    }
}
