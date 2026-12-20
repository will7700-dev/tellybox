package com.tellybox.app.data

/**
 * Providers tag a title's language with a short code, e.g. "EN - Title", "|ENG| Title",
 * "[EN] Title", or a category such as "EN | Action" / "English Movies". A title counts as English
 * when its name or category contains, as a separate word:
 *  - the upper-case tag EN or ENG, or
 *  - the word "English" in any letter case.
 * Lower-case "en"/"eng" are ignored (they are common words in other languages).
 */
object Language {
    private val TAG = Regex("(?<![A-Za-z])(EN|ENG)(?![A-Za-z])")
    private val WORD = Regex("(?<![A-Za-z])english(?![A-Za-z])", RegexOption.IGNORE_CASE)
    private val LEADING_TAG = Regex("^\\s*[\\[(|]?\\s*(EN|ENG|ENGLISH)\\s*[\\])|:\\-]+\\s*")

    fun isEnglish(vararg texts: String?): Boolean =
        texts.any { it != null && (TAG.containsMatchIn(it) || WORD.containsMatchIn(it)) }

    /** "EN - The Movie" -> "The Movie" for display. */
    fun cleanTitle(name: String): String = name.replace(LEADING_TAG, "").ifBlank { name }
}
