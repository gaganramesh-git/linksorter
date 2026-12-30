package linksorter.app

import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

// No network needed: every case is refused before a connection is opened. The messages are checked
// because a failed connection would also throw IOException and hide a missing check.
class FetcherTest {
    private fun refusal(url: String) = assertThrows(url, IOException::class.java) { Fetcher.fetch(url) }.message.orEmpty()

    @Test fun `refuses the phone itself and the local network`() {
        listOf(
            "https://127.0.0.1/",
            "https://[::1]/",
            "https://192.168.1.1/admin",
            "https://10.0.0.5/",
            "https://172.16.0.1/",
            "https://169.254.169.254/latest/meta-data/",
            "https://[fd00::1]/",
        ).forEach { url -> assertTrue(url, refusal(url).startsWith("local address")) }
    }

    @Test fun `http is upgraded to https before the local check`() {
        assertTrue(refusal("http://192.168.1.1/").startsWith("local address"))
    }

    @Test fun `only https is fetched`() {
        assertTrue(refusal("ftp://example.com/file").startsWith("not https"))
    }
}
