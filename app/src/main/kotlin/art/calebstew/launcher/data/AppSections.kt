package art.calebstew.launcher.data

import android.icu.text.AlphabeticIndex
import art.calebstew.launcher.search.normalizeForSearch
import java.text.BreakIterator
import java.text.Normalizer
import java.util.Locale

/**
 * One section of a drawer tab for the fast scroller: the apps under one letter ([label]), or
 * private space (null [label]: it shows a lock). [first] is its first app (null for private
 * space), and [offset] its first item's position in the tab's list of sections' items (see
 * [drawerIndex]).
 */
data class IndexSection<T>(val label: String?, val first: T?, val offset: Int)

/**
 * The fast scroller's sections for [page], in order: a run of apps with the same [letterOf]
 * is a section, as is private space (its bar and any apps under it, as one). The paused work
 * message isn't a section, but still counts as an item. Offsets count items as the drawer
 * lists them: one per app, one for the paused message, and one for private space's bar.
 */
fun <T> drawerIndex(page: DrawerPage<T>, letterOf: (T) -> String): List<IndexSection<T>> {
    val sections = ArrayList<IndexSection<T>>()
    var offset = 0
    for (section in page.sections) {
        when (section) {
            is DrawerSection.Apps -> section.apps.forEach { app ->
                val letter = letterOf(app)
                if (sections.lastOrNull()?.label != letter) sections += IndexSection(letter, app, offset)
                offset++
            }
            DrawerSection.WorkPaused -> offset++
            DrawerSection.PrivateLocked -> sections += IndexSection<T>(null, null, offset++)
            is DrawerSection.PrivateApps -> {
                sections += IndexSection<T>(null, null, offset)
                offset += 1 + section.apps.size
            }
        }
    }
    return sections
}

/**
 * Which of the sections starting at [starts] (ascending item positions) the fast scroller
 * points at when dragged [fraction] (0 = top, 1 = bottom) of the way down a list of [end]
 * items: proportional to the items, so a long section takes more of the track.
 */
fun sectionAt(starts: List<Int>, fraction: Float, end: Int): Int {
    if (starts.isEmpty()) return -1
    val first = starts.first()
    val position = first + fraction.coerceIn(0f, 1f) * (end - first).coerceAtLeast(0)
    return starts.indexOfLast { it <= position }.coerceAtLeast(0)
}

/**
 * The drawer's section letters, as on Pixel: ICU's alphabetic index for the user's [locales]
 * (and English, as Launcher3 adds), so the letters follow the same locale-aware collation the
 * apps are sorted by: "Éclair" under E, Swedish "Ö" after Z, Chinese by pinyin, Japanese by
 * kana row. Names starting with a digit, symbol or emoji go under [NON_LETTER]; letters the
 * index has no bucket for (another script) fall back to their first character ([fallbackLetter]).
 *
 * Building the index takes a few milliseconds: do it off the main thread.
 */
class SectionLetters(locales: List<Locale>) {
    private val locale = locales.firstOrNull() ?: Locale.getDefault()

    // Never fatal: without the index, every name gets its first character.
    private val index: AlphabeticIndex.ImmutableIndex<Any>? = runCatching {
        AlphabeticIndex<Any>(locale).apply {
            setMaxLabelCount(MAX_LABELS)
            locales.drop(1).forEach { addLabels(it) }
            addLabels(Locale.ENGLISH)
        }.buildImmutableIndex()
    }.getOrNull()

    fun letterOf(label: String): String {
        val name = label.trim()
        if (name.isEmpty() || !Character.isLetter(name.codePointAt(0))) return NON_LETTER
        val bucket = index?.let { runCatching { it.getBucket(it.getBucketIndex(name)) }.getOrNull() }
        if (bucket != null && bucket.labelType == AlphabeticIndex.Bucket.LabelType.NORMAL && bucket.label.isNotBlank()) return bucket.label
        return fallbackLetter(name, locale)
    }

    companion object {
        /** Where names that don't start with a letter go. */
        const val NON_LETTER = "#"
        private const val MAX_LABELS = 300
    }
}

/**
 * [label]'s first character (grapheme), without accents and in upper case: the section of a
 * name the alphabetic index has no bucket for, or [SectionLetters.NON_LETTER] if it doesn't
 * start with a letter.
 */
fun fallbackLetter(label: String, locale: Locale): String {
    val name = label.trim()
    if (name.isEmpty() || !Character.isLetter(name.codePointAt(0))) return SectionLetters.NON_LETTER
    val graphemes = BreakIterator.getCharacterInstance(locale).apply { setText(name) }
    val end = graphemes.next().takeIf { it != BreakIterator.DONE } ?: name.length
    val letter = normalizeForSearch(name.substring(0, end)).uppercase(locale)
    return Normalizer.normalize(letter, Normalizer.Form.NFC).ifEmpty { SectionLetters.NON_LETTER }
}
