package com.webstream.shared

/** Picks the best translation from a map keyed by language tag. */
object LocalizedText {

    /** Key for text that is the same in every language, such as a name the user typed. */
    const val ANY_LANGUAGE = "und"

    private val traditionalRegions = setOf("tw", "hk", "mo")

    /** Tries the exact tag, then the language alone, then English, then whatever there is. */
    fun pick(texts: Map<String, String>, languageTag: String): String {
        val wanted = canonical(languageTag)
        val byTag = texts.mapKeys { canonical(it.key) }
        return byTag[wanted]
            ?: byTag[wanted.substringBefore('-')]
            ?: byTag.entries.firstOrNull { it.key.substringBefore('-') == wanted.substringBefore('-') }?.value
            ?: byTag["en"]
            ?: texts.values.first()
    }

    /**
     * Chinese is told apart by script, not region: zh-TW and zh-Hant-HK both mean zh-hant.
     * Other languages keep their full tag.
     */
    private fun canonical(tag: String): String {
        val parts = tag.replace('_', '-').lowercase().split('-')
        if (parts.first() != "zh") return parts.joinToString("-")
        return when {
            "hant" in parts -> "zh-hant"
            "hans" in parts -> "zh-hans"
            parts.any { it in traditionalRegions } -> "zh-hant"
            else -> "zh-hans"
        }
    }
}
