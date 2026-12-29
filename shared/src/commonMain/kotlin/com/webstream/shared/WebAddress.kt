package com.webstream.shared

/** Web address handling that behaves the same on every platform, including for Chinese domains. */
object WebAddress {

    /** Second-level names under which countries register domains, as in example.co.uk. */
    private val sharedNames = setOf("ac", "co", "com", "edu", "gob", "gov", "go", "ne", "net", "nom", "or", "org")

    /** Services whose customers each get a subdomain, so that those are separate websites. */
    private val sharedDomains = setOf(
        "appspot.com", "azurewebsites.net", "blogspot.com", "cloudfront.net", "firebaseapp.com", "fly.dev",
        "github.io", "gitlab.io", "herokuapp.com", "netlify.app", "onrender.com", "pages.dev", "vercel.app",
        "web.app", "workers.dev",
    )

    fun isWeb(url: String): Boolean =
        url.startsWith("http://", ignoreCase = true) || url.startsWith("https://", ignoreCase = true)

    /** Turns what the user typed into a web address, or null if it cannot be one. */
    fun normalize(input: String): String? {
        val text = input.trim()
        if (text.isEmpty() || text.any { it.isWhitespace() }) return null
        val url = if ("://" in text) text else "https://$text"
        if (!isWeb(url)) return null
        val authority = authorityOf(url)
        // Chinese keyboards type a full-width stop and colon.
        val fixed = authority.replace('。', '.').replace('：', ':')
        val start = url.indexOf("://") + 3
        return url.replaceRange(start, start + authority.length, fixed).takeIf { hostOf(it) != null }
    }

    /** The lower-case host in its ASCII form, as browsers report it, or null if there is none. */
    fun hostOf(url: String): String? =
        displayHostOf(url)?.let(::toAscii)

    /** The lower-case host as written, so that a Chinese domain stays readable. */
    fun displayHostOf(url: String): String? {
        if (!isWeb(url)) return null
        val host = authorityOf(url).substringAfterLast('@')
            .let { if (it.startsWith('[')) it.substringBefore(']') + "]" else it.substringBefore(':') }
            .lowercase().removeSuffix(".")
        val labels = host.split('.')
        return host.takeIf { labels.none(String::isEmpty) }
    }

    fun isSameOrSubdomain(host: String, domain: String): Boolean =
        host == domain || host.endsWith(".$domain")

    /**
     * The registrable domain of a host, such as example.co.uk for www.example.co.uk. Goes by general rules
     * rather than the full public suffix list, which is large and changes often.
     */
    fun domainOf(host: String): String {
        val labels = host.split('.')
        if (labels.size < 3 || labels.last().all { it in '0'..'9' }) return host // Includes IP addresses.
        val lastTwo = labels.takeLast(2).joinToString(".")
        val shared = lastTwo in sharedDomains || (labels.last().length == 2 && labels[labels.size - 2] in sharedNames)
        return if (shared) labels.takeLast(3).joinToString(".") else lastTwo
    }

    /** Converts an international domain such as 例子.中国 to its "xn--" form. */
    fun toAscii(host: String): String = host.lowercase().split('.').joinToString(".") { label ->
        if (label.all { it.code < 128 }) label else "xn--" + Punycode.encode(label)
    }

    /** Encodes text as UTF-8 for use inside a query. */
    fun percentEncode(text: String): String = buildString {
        for (byte in text.encodeToByteArray()) {
            val value = byte.toInt() and 0xFF
            val char = value.toChar()
            if (char in 'a'..'z' || char in 'A'..'Z' || char in '0'..'9' || char in "-._~") {
                append(char)
            } else {
                append('%').append(value.toString(16).uppercase().padStart(2, '0'))
            }
        }
    }

    /** Decodes %XX as UTF-8, returning the text unchanged if it is not valid UTF-8. */
    fun percentDecode(text: String): String {
        val bytes = ArrayList<Byte>()
        val source = text.encodeToByteArray()
        var i = 0
        while (i < source.size) {
            val hex = if (source[i] == '%'.code.toByte() && i + 2 < source.size) {
                val high = hexDigit(source[i + 1])
                val low = hexDigit(source[i + 2])
                if (high >= 0 && low >= 0) high * 16 + low else -1
            } else {
                -1
            }
            if (hex >= 0) {
                bytes += hex.toByte()
                i += 3
            } else {
                bytes += source[i]
                i++
            }
        }
        return try {
            bytes.toByteArray().decodeToString(throwOnInvalidSequence = true)
        } catch (_: CharacterCodingException) {
            text
        }
    }

    private fun hexDigit(byte: Byte): Int = when (val char = byte.toInt().toChar()) {
        in '0'..'9' -> char - '0'
        in 'a'..'f' -> char - 'a' + 10
        in 'A'..'F' -> char - 'A' + 10
        else -> -1
    }

    private fun authorityOf(url: String): String =
        url.substringAfter("://").takeWhile { it != '/' && it != '?' && it != '#' }
}

/** Punycode encoder from RFC 3492, using its parameter names. */
internal object Punycode {

    private const val BASE = 36
    private const val T_MIN = 1
    private const val T_MAX = 26

    fun encode(label: String): String {
        val points = codePoints(label)
        val output = StringBuilder()
        points.filter { it < 128 }.forEach { output.append(it.toChar()) }
        val basicCount = output.length
        if (basicCount > 0) output.append('-')

        var n = 128
        var delta = 0
        var bias = 72
        var handled = basicCount
        while (handled < points.size) {
            val next = points.filter { it >= n }.min()
            delta += (next - n) * (handled + 1)
            n = next
            for (point in points) {
                if (point < n) delta++
                if (point == n) {
                    var q = delta
                    var k = BASE
                    while (true) {
                        val t = (k - bias).coerceIn(T_MIN, T_MAX)
                        if (q < t) break
                        output.append(digit(t + (q - t) % (BASE - t)))
                        q = (q - t) / (BASE - t)
                        k += BASE
                    }
                    output.append(digit(q))
                    bias = adapt(delta, handled + 1, handled == basicCount)
                    delta = 0
                    handled++
                }
            }
            delta++
            n++
        }
        return output.toString()
    }

    private fun adapt(initialDelta: Int, count: Int, first: Boolean): Int {
        var delta = if (first) initialDelta / 700 else initialDelta / 2
        delta += delta / count
        var k = 0
        while (delta > (BASE - T_MIN) * T_MAX / 2) {
            delta /= BASE - T_MIN
            k += BASE
        }
        return k + (BASE - T_MIN + 1) * delta / (delta + 38)
    }

    private fun digit(value: Int): Char = if (value < 26) 'a' + value else '0' + (value - 26)

    private fun codePoints(text: String): List<Int> = buildList {
        var i = 0
        while (i < text.length) {
            val char = text[i++]
            if (char.isHighSurrogate() && i < text.length && text[i].isLowSurrogate()) {
                add(0x10000 + ((char.code - 0xD800) shl 10) + (text[i++].code - 0xDC00))
            } else {
                add(char.code)
            }
        }
    }
}
