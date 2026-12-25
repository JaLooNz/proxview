package proxview.core.share

/**
 * A small web page with files to download, for phones and computers in the same network. It answers one request at a
 * time and knows nothing about sockets. The address has a random part, without it there is nothing to see.
 */
class SharePage(private val files: List<SharedFile>, private val secret: String) {
    val path get() = "/$secret"

    /** `request`: the first line, "GET /... HTTP/1.1". Returns the whole answer */
    fun respond(request: String): ByteArray {
        val parts = request.trim().split(' ')
        if (parts.size < 2 || parts[0] != "GET") return answer("405 Method Not Allowed", "text/plain", "Only GET".encodeToByteArray())
        val target = parts[1].substringBefore('?')
        if (target == path || target == "$path/") return answer("200 OK", "text/html; charset=utf-8", index())
        val number = if (target.startsWith("$path/")) target.removePrefix("$path/").substringBefore('/').toIntOrNull() else null
        val file = number?.let { files.getOrNull(it) } ?: return answer("404 Not Found", "text/plain", "Not found".encodeToByteArray())
        return answer("200 OK", file.mime, file.data, "Content-Disposition: attachment; filename=\"${safe(file.name)}\"\r\n")
    }

    private fun index(): ByteArray = buildString {
        append("<!doctype html><html lang=en><meta name=viewport content='width=device-width'><title>ProxView</title>")
        append("<style>body{font:18px system-ui;margin:2em auto;max-width:30em;padding:0 1em}a{display:block;padding:1em;margin:.5em 0;background:#0b6e4f;color:#fff;border-radius:.6em;text-decoration:none}small{opacity:.8}</style>")
        append("<h1>ProxView</h1>")
        files.forEachIndexed { i, f ->
            append("<a href='$path/$i/${safe(f.name)}'>${safe(f.name)}<br><small>${f.data.size} bytes</small></a>")
        }
        append("</html>")
    }.encodeToByteArray()

    private fun safe(s: String) = s.map { if (it.isLetterOrDigit() && it.code < 128 || it in "._-") it else '_' }.joinToString("")

    private fun answer(status: String, mime: String, body: ByteArray, more: String = ""): ByteArray =
        "HTTP/1.1 $status\r\nContent-Type: $mime\r\nContent-Length: ${body.size}\r\nCache-Control: no-store\r\nX-Content-Type-Options: nosniff\r\n${more}Connection: close\r\n\r\n".encodeToByteArray() + body
}
