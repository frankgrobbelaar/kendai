package io.github.frankgrobbelaar.kendai.ui.details

import android.os.LocaleList
import java.util.Locale

/**
 * The language [tag] names, as people read it in the device's language: "English" for "en" or
 * "eng", "Portuguese (Brazil)" for "pt-BR"; the tag itself if Android doesn't know it.
 */
internal fun languageName(tag: String, on: Locale = Locale.getDefault()): String {
    val trimmed = tag.trim()
    val name = Locale.forLanguageTag(trimmed).getDisplayName(on)
    return if (name.isBlank() || name.equals(trimmed, ignoreCase = true)) trimmed
    else name.replaceFirstChar { it.titlecase(on) }
}

/**
 * The languages a book can be said to be written in, as BCP 47 tags: those the device is set to
 * first, then every language Android knows, by name.
 */
internal fun languageChoices(on: Locale = Locale.getDefault()): List<String> {
    val device = LocaleList.getDefault().let { list -> (0 until list.size()).map { list[it] } }
    val own = device.map { it.language }.filter { it.isNotEmpty() }.distinct()
    val all =
        Locale.getAvailableLocales()
            .map { it.language }
            .filter { it.isNotEmpty() && it !in own }
            .distinct()
            .sortedBy { languageName(it, on).lowercase(on) }
    return own + all
}
