package linksorter.app

import linksorter.core.Post
import linksorter.core.UNSURE
import linksorter.core.postText
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.channels.FileChannel

private val assets = File("src/main/assets")
private val shared by lazy {
    val model = File(assets, "model.onnx").inputStream().channel.use { it.map(FileChannel.MapMode.READ_ONLY, 0, it.size()) }
    Topics(model) { File(assets, it).inputStream() }
}
internal fun topics() = shared

/** The real model on made-up posts in English, Kannada and Hindi. */
class TopicsTest {
    private val examples = mapOf(
        "Cooking" to listOf("Easy tomato chutney recipe for dosa", "ರುಚಿಯಾದ ಬಿಸಿಬೇಳೆ ಬಾತ್ ಮಾಡುವ ವಿಧಾನ", "घर पर पनीर की सब्जी कैसे बनाएं आसान रेसिपी"),
        "Rangoli" to listOf("Simple dot rangoli design for beginners", "ಹಬ್ಬಕ್ಕೆ ಸುಲಭವಾದ ಚುಕ್ಕಿ ರಂಗೋಲಿ", "दिवाली के लिए सुंदर रंगोली डिजाइन"),
        "Health & remedies" to listOf("Home remedy for knee pain and joint swelling", "ಮಂಡಿ ನೋವಿಗೆ ಮನೆಮದ್ದು ಈ ಎಲೆಯಿಂದ", "शुगर कंट्रोल करने का घरेलू नुस्खा"),
        "Lifestyle" to listOf("My simple daily routine and lifestyle vlog", "ನನ್ನ ದಿನಚರಿ ಮತ್ತು ಸರಳ ಜೀವನಶೈಲಿ", "मेरी सुबह की दिनचर्या और जीवनशैली"),
        "Farming" to listOf("How to increase coconut yield with organic manure", "ಅಡಿಕೆ ತೋಟಕ್ಕೆ ಗೊಬ್ಬರ ಯಾವಾಗ ಹಾಕಬೇಕು", "टमाटर की खेती से किसान की कमाई"),
        "Temples & devotion" to listOf("Ancient Shiva temple and its story", "ಶ್ರೀ ಮಂಜುನಾಥ ಸ್ವಾಮಿ ದೇವಸ್ಥಾನದ ವಿಶೇಷ ಪೂಜೆ", "हनुमान मंदिर के दर्शन और पूजा"),
        "Government & schemes" to listOf("Apply online for the new ration card", "ರೇಷನ್ ಕಾರ್ಡ್ ಇ-ಕೆವೈಸಿ ಮಾಡುವುದು ಹೇಗೆ", "आधार कार्ड में मोबाइल नंबर कैसे जोड़ें सरकारी नियम"),
        "Cars & bikes" to listOf("Check these things before buying a used car", "ಹಳೆಯ ಬೈಕ್ ಮೈಲೇಜ್ ಹೆಚ್ಚಿಸುವುದು ಹೇಗೆ", "बाइक का इंजन ऑयल कब बदलें"),
        "Travel" to listOf("3 days Ooty trip plan with stay", "ಚಿಕ್ಕಮಗಳೂರು ಪ್ರವಾಸಕ್ಕೆ ನೋಡಬೇಕಾದ ಸ್ಥಳಗಳು", "मनाली घूमने की पूरी जानकारी टूर पैकेज"),
        "Phone & computer tips" to listOf("Turn off these hidden settings on your phone", "ಮೊಬೈಲ್ ಬ್ಯಾಟರಿ ಬೇಗ ಖಾಲಿಯಾಗುತ್ತಿದೆಯೇ ಈ ಸೆಟ್ಟಿಂಗ್ ಬದಲಿಸಿ", "फोन की स्टोरेज खाली करने की ट्रिक"),
    )

    private fun post(text: String, chosen: String? = null) = postText(text, null).let { Post("https://a.com/1", it, topics().meaning(it), chosen) }

    @Test fun `the same subject lands together in all three languages`() {
        val wrong = examples.flatMap { (want, texts) -> texts.map { it to want } }.let { all ->
            all.zip(topics().sorterForTest().sort(all.map { post(it.first) })).filter { (example, got) -> example.second != got }
        }
        assertTrue(wrong.joinToString("\n") { "${it.first.first}: want ${it.first.second}, got ${it.second}" }, wrong.size <= 2)
    }

    @Test fun `a post that says nothing is left unsure`() {
        val texts = listOf("Nagesh Kumar", "Share & Save", "#reels #viral #trending #fyp", "", "9988776655")
        assertEquals(texts.map { UNSURE }, topics().sorterForTest().sort(texts.map(::post)))
    }

    @Test fun `a category the user makes up is learned from their links`() {
        val mine = listOf(post("Mehndi design for bridal hands", "Bridal"), post("ಮದುವೆ ಹೆಣ್ಣಿನ ಮೆಹಂದಿ ಡಿಸೈನ್", "Bridal"))
        val new = post("Latest bridal mehndi designs for full hands")
        assertEquals("Bridal", topics().sorterForTest().sort(listOf(new), mine + new).single())
        assertEquals(listOf("Bridal", "Bridal"), topics().sorterForTest().sort(mine)) // the user's own choice always stands
    }
}
