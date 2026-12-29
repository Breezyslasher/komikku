package exh.recs.match

import com.aallam.similarity.NormalizedLevenshtein

/** Lowercase letters and digits only, in any script, so case and punctuation don't matter. */
internal fun normalizeTitle(title: String): String = title.lowercase().filter(Char::isLetterOrDigit)

private val WORD_SEPARATOR = Regex("""[^\p{L}\p{N}']+""")

internal fun titleWords(title: String): List<String> = title.split(WORD_SEPARATOR).filter { it.isNotEmpty() }

/** Titles at least this similar are taken for the same one, spelled differently. */
internal const val STRONG_TITLE_MATCH = 0.9

private val levenshtein = NormalizedLevenshtein()

/** From 0 to 1, ignoring case and punctuation. */
internal fun titleSimilarity(first: String, second: String): Double {
    val a = normalizeTitle(first)
    val b = normalizeTitle(second)
    // Long titles of sequels can differ in nothing but the number.
    if (a.isEmpty() || b.isEmpty() || a.filter(Char::isDigit) != b.filter(Char::isDigit)) return 0.0
    return levenshtein.similarity(a, b)
}

// Every bracket is escaped because Android's regex engine rejects some bare ones the JVM accepts.
private val BRACKETED_TEXT =
    Regex("""\([^\(\)]*\)|\[[^\[\]]*\]|\{[^\{\}]*\}|【[^【】]*】|（[^（）]*）""")

// Only wording that describes a release. Words like "color" or "edition" alone can end a real title.
private val TRAILING_RELEASE_WORDS = Regex(
    """(?:[\s\-–—:|~]+(?:official(?:ly)?|uncensored|(?:digital(?:ly)?[\s-]+)?colou?red|full[\s-]+colou?r)""" +
        """(?:\s+(?:comics?|edition|version|translation))?)+\s*$""",
    RegexOption.IGNORE_CASE,
)

/** Drops what sources add to titles, e.g. "(Official)" or "- Digital Colored Comics". */
internal fun stripReleaseWording(title: String): String {
    var stripped = title
    // Repeated for nested brackets.
    while (true) {
        val next = stripped.replace(BRACKETED_TEXT, " ")
        if (next == stripped) break
        stripped = next
    }
    return stripped.replace(TRAILING_RELEASE_WORDS, "")
        .replace(Regex("""\s+"""), " ")
        .trim(' ', '-', '–', '—', ':', '|', '~')
        .ifEmpty { title }
}
