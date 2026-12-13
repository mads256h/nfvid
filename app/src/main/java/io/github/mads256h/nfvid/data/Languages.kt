package io.github.mads256h.nfvid.data

import java.text.Collator
import java.util.Locale

/** A language the user can prefer: an ISO 639-1 code and its name. */
data class Language(val code: String, val name: String)

object Languages {
    /** Name of [code] in the device language, e.g. "English" for "en"; the code if unknown. */
    fun name(code: String): String {
        val name = Locale.forLanguageTag(code).getDisplayLanguage(Locale.getDefault())
        return if (name.isEmpty() || name == code) code else name.replaceFirstChar { it.titlecase(Locale.getDefault()) }
    }

    /**
     * All ISO 639-1 (two-letter) languages that have a name, sorted by name.
     * Android also lists hundreds of rare ISO 639-2 languages; those are left out.
     */
    val all: List<Language> by lazy {
        val collator = Collator.getInstance()
        Locale.getISOLanguages()
            .filter { it.length == 2 }
            .map { Language(it, name(it)) }
            .filter { it.name != it.code }
            .sortedWith { a, b -> collator.compare(a.name, b.name) }
    }

    /** Shown first when picking: the device language and English. */
    fun suggested(): List<Language> =
        listOf(Locale.getDefault().language, "en").distinct().map { Language(it, name(it)) }
}
