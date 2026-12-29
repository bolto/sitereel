package com.webstream.shared

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class WebAddressTest {

    @Test
    fun normalizesTypedAddresses() {
        assertEquals("https://example.com/a", WebAddress.normalize(" example.com/a "))
        assertEquals("http://example.com", WebAddress.normalize("http://example.com"))
        assertEquals("https://www.example.com:8080/。", WebAddress.normalize("www。example。com：8080/。"))
        listOf("", "two words", "两个　词", "javascript://alert", "https://", "a..b").forEach {
            assertNull(WebAddress.normalize(it), it)
        }
    }

    @Test
    fun findsHost() {
        assertEquals("example.com", WebAddress.hostOf("https://user@Example.com:8080/a@b"))
        assertEquals("example.com", WebAddress.hostOf("https://example.com?u=a|b"))
        assertEquals("[::1]", WebAddress.hostOf("http://[::1]:80/"))
        assertNull(WebAddress.hostOf("about:blank"))
    }

    @Test
    fun findsRegistrableDomain() {
        mapOf(
            "example.com" to "example.com",
            "a.b.example.com" to "example.com",
            "www.example.co.uk" to "example.co.uk",
            "example.co.uk" to "example.co.uk",
            "www.example.com.cn" to "example.com.cn",
            "www.example.tv" to "example.tv",
            "someone.github.io" to "someone.github.io",
            "a.someone.github.io" to "someone.github.io",
            "127.0.0.1" to "127.0.0.1",
            "[::1]" to "[::1]",
            "localhost" to "localhost",
        ).forEach { (host, domain) -> assertEquals(domain, WebAddress.domainOf(host), host) }
    }

    @Test
    fun convertsInternationalDomains() {
        assertEquals("xn--fsqu00a.xn--fiqs8s", WebAddress.hostOf("https://例子.中国/"))
        assertEquals("xn--fsqu00a.xn--fiqz9s", WebAddress.hostOf("https://例子.中國/"))
        assertEquals("xn--bcher-kva.example", WebAddress.hostOf("https://Bücher.example"))
    }

    @Test
    fun decodesOnlyValidText() {
        assertEquals("中文", WebAddress.percentDecode("%E4%B8%AD%e6%96%87"))
        assertEquals("%D6%D0", WebAddress.percentDecode("%D6%D0")) // GBK, not UTF-8
        assertEquals("100%", WebAddress.percentDecode("100%"))
        assertEquals("%zz", WebAddress.percentDecode("%zz"))
    }
}
