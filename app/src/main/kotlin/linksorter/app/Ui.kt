package linksorter.app

import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import linksorter.core.UNSURE

val Ink = Color(0xFF12151C)
val Raised = Color(0xFF1F2430)
val Paper = Color(0xFFF3F5F9)
val Soft = Color(0xFFB4BCCB)
private val Grey = Color(0xFFAAB2C0)

private val bright = listOf(0xFFFFC93C, 0xFF5FE0A4, 0xFF7FB8FF, 0xFFFF8F6B, 0xFFFF9ED2, 0xFFC9A7FF, 0xFF6FE3E1, 0xFFD8E26B, 0xFFFFB37A).map(::Color)

/** Each category keeps one colour everywhere. The common ones are fixed so neighbours differ; the rest follow from the name. */
fun colourOf(category: String): Color = when (category) {
    UNSURE -> Grey
    "Farming" -> bright[1]; "Phone & computer tips" -> bright[2]; "Health & remedies" -> bright[3]; "Politics" -> bright[5]
    "Travel" -> bright[6]; "Temples & devotion" -> bright[0]; "Gadgets & appliances" -> bright[4]; "Government & schemes" -> bright[7]
    else -> bright[Math.floorMod(category.hashCode(), bright.size)]
}

fun ComponentActivity.show(content: @Composable () -> Unit) {
    val bars = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
    enableEdgeToEdge(bars, bars)
    setContent {
        MaterialTheme(
            darkColorScheme(
                primary = Paper, onPrimary = Ink, background = Ink, onBackground = Paper, surface = Ink, onSurface = Paper,
                onSurfaceVariant = Soft, surfaceContainerLow = Raised, surfaceContainerHigh = Raised, outline = Soft,
                inverseSurface = Paper, inverseOnSurface = Ink, inversePrimary = Ink,
            ),
            content = content,
        )
    }
}

private val VIEWS = Regex("""^[\d.,]+[KM]? (views|likes|reactions).*?\|\s*""")
private val SITE_TAIL = Regex("""(\s+on Reels)?\s*\|\s*Facebook$|\s*\|\s*LinkedIn$""")

/** A title without the site's own clutter ("12M views • 307K likes | Reel by …"). */
fun Link.headline(): String = title?.replace(VIEWS, "")?.replace(SITE_TAIL, "")?.trim()?.ifEmpty { null } ?: url.substringAfter("://").removePrefix("www.")

fun Link.site(): String {
    val host = url.substringAfter("://").substringBefore('/').lowercase().removePrefix("www.").removePrefix("m.")
    return when (host) {
        "facebook.com" -> "Facebook"; "instagram.com" -> "Instagram"; "youtube.com", "youtu.be" -> "YouTube"
        "x.com", "twitter.com" -> "X"; "linkedin.com" -> "LinkedIn"; "threads.com", "threads.net" -> "Threads"; else -> host
    }
}

/** The link's picture, or its own words when it has none. */
@Composable
fun Picture(link: Link, modifier: Modifier, words: TextStyle, inset: Dp) {
    val pictures = LocalContext.current.let { remember { Pictures(it) } }
    val picture by produceState(pictures.cached(link.id), link) { if (value == null) value = withContext(Dispatchers.IO) { pictures.load(link.id) } }
    Box(modifier.background(Color(0xFF2F3646))) {
        val shown = picture
        if (shown != null) Image(shown.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        else Text(link.headline(), Modifier.padding(inset), color = Paper, style = words, overflow = TextOverflow.Clip)
    }
}
