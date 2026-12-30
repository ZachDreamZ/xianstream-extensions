package app.xianstream.extension.common

object HtmlText {
    private val NUMERIC_ENTITY = Regex("""&#(\d+);""")
    private val HEX_ENTITY = Regex("""&#[xX]([0-9a-fA-F]+);""")

    fun attr(tag: String, name: String): String? {
        val pattern = "\\b" + Regex.escape(name) + "\\s*=\\s*(?:\"([^\"]*)\"|'([^']*)')"
        val match = Regex(pattern, RegexOption.IGNORE_CASE).find(tag) ?: return null
        val raw = match.groupValues[1].ifBlank { match.groupValues[2] }
        return unescape(raw)
    }

    fun firstGroup(html: String, regex: Regex): String? =
        regex.find(html)?.groupValues?.get(1)

    fun cleanText(raw: String): String = unescape(
        raw
            .replace(Regex("""<br\s*/?>""", RegexOption.IGNORE_CASE), "\n")
            .replace(Regex("""<[^>]+>"""), " "),
    ).replace(Regex("""\s+"""), " ").trim()

    fun unescape(raw: String): String {
        var text = raw
        text = NUMERIC_ENTITY.replace(text) { match ->
            match.groupValues[1].toIntOrNull()?.toChar()?.toString() ?: match.value
        }
        text = HEX_ENTITY.replace(text) { match ->
            match.groupValues[1].toIntOrNull(16)?.toChar()?.toString() ?: match.value
        }
        return text
            .replace("&amp;", "&")
            .replace("&quot;", "\"")
            .replace("&#039;", "'")
            .replace("&#39;", "'")
            .replace("&apos;", "'")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace("&nbsp;", " ")
            .replace("&hellip;", "…")
            .replace("&mdash;", "—")
            .replace("&ndash;", "–")
            .replace("&rsquo;", "’")
            .replace("&lsquo;", "‘")
            .replace("&ldquo;", "“")
            .replace("&rdquo;", "”")
    }

    fun decodeBase64(value: String): String? {
        val cleaned = value.replace("\\s".toRegex(), "")
        val padded = cleaned + "=".repeat((4 - cleaned.length % 4) % 4)
        return runCatching {
            String(java.util.Base64.getDecoder().decode(padded), Charsets.UTF_8)
        }.recoverCatching {
            String(java.util.Base64.getMimeDecoder().decode(padded), Charsets.UTF_8)
        }.recoverCatching {
            String(java.util.Base64.getUrlDecoder().decode(padded), Charsets.UTF_8)
        }.getOrNull()
    }
}
