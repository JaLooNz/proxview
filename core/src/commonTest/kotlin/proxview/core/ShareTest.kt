package proxview.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import proxview.core.share.QrCode
import proxview.core.share.SharePage
import proxview.core.share.SharedFile

class ShareTest {
    private val page = SharePage(listOf(SharedFile("a b.csv", "text/csv", "1;2".encodeToByteArray())), "s3cret")

    private fun get(path: String) = page.respond("GET $path HTTP/1.1").decodeToString()

    @Test
    fun files() {
        assertTrue("a_b.csv" in get("/s3cret"))
        val file = get("/s3cret/0/a_b.csv")
        assertTrue(file.startsWith("HTTP/1.1 200 OK\r\n") && file.endsWith("\r\n\r\n1;2"))
    }

    @Test
    fun nothingWithoutTheSecret() {
        for (p in listOf("/", "/s3cre", "/s3cret2", "/0", "/s3cret/1", "/s3cret/../x", "/s3cret/-1")) assertTrue(get(p).startsWith("HTTP/1.1 404"), p)
        assertTrue(page.respond("POST /s3cret HTTP/1.1").decodeToString().startsWith("HTTP/1.1 405"))
        assertTrue(page.respond("").decodeToString().startsWith("HTTP/1.1 405"))
    }

    @Test
    fun qrCode() {
        assertEquals(21, assertNotNull(QrCode.of("http://a.b/c")).size)
        assertEquals(29, assertNotNull(QrCode.of("http://192.168.178.123:50123/aB3dE6gH")).size + 0)
        assertNull(QrCode.of("x".repeat(107)))
    }
}
