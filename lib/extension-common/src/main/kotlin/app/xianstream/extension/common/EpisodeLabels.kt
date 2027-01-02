package app.xianstream.extension.common

object EpisodeLabels {
    private const val VALUE = """\d+(?:\.\d+)?"""
    private val numbered = Regex("""\b(?:episode|ep)\.?\s*#?\s*($VALUE)""", RegexOption.IGNORE_CASE)
    private val badge = Regex("""^($VALUE(?:\s*(?:&|[-–+])\s*$VALUE)*)(?![\dA-Za-z])""")
    private val boundary = Regex("""</a\s*>|<a\s|</li\s*>""", RegexOption.IGNORE_CASE)

    // An incomplete card must never borrow the next link's title or date.
    fun linkBody(html: String, start: Int): String {
        val end = boundary.find(html, start)?.range?.first ?: return ""
        return html.substring(start, end)
    }

    fun number(badgeText: String, linkNumber: String, title: String): String {
        val text = badgeText.trim()
        return badge.find(text)?.groupValues?.get(1)
            ?: numbered.find(text)?.groupValues?.get(1)
            ?: linkNumber.ifBlank { numbered.find(title)?.groupValues?.get(1).orEmpty() }
    }

    fun name(raw: String, number: String): String {
        val title = raw.trim { it.isWhitespace() || it.category == CharCategory.FORMAT }
        if (title.isEmpty() || title.equals("null", true) || title.equals("Episode", true) || title == number) {
            return if (number.isBlank()) "Episode" else "Episode $number"
        }
        if (number.isBlank() || numbered.containsMatchIn(title)) return title
        return "Episode $number — $title"
    }
}
