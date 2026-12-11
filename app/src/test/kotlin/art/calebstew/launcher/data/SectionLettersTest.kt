package art.calebstew.launcher.data

import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.Locale

/**
 * The fast scroller's letters ([SectionLetters]) from ICU's alphabetic index (android.icu,
 * hence Robolectric), in several locales; and that sorted as the drawer sorts its apps, each
 * letter is one run.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class SectionLettersTest {
    private fun letters(vararg locales: Locale) = SectionLetters(locales.toList())

    @Test
    fun english() {
        val en = letters(Locale.US)
        assertEquals("A", en.letterOf("Amazon"))
        assertEquals("E", en.letterOf("Éclair"))
        assertEquals("O", en.letterOf("Öffi"))
        assertEquals("Z", en.letterOf("zoom"))
        assertEquals("#", en.letterOf("1Password"))
        assertEquals("#", en.letterOf("😀 Faces"))
        assertEquals("#", en.letterOf("@Home"))
    }

    @Test
    fun `swedish letters after Z`() {
        val sv = letters(Locale.forLanguageTag("sv-SE"))
        assertEquals("Å", sv.letterOf("Åhléns"))
        assertEquals("Ö", sv.letterOf("Östgöta"))
        assertEquals("Z", sv.letterOf("Zalando"))
    }

    @Test
    fun `german umlauts go with their letter`() {
        assertEquals("U", letters(Locale.GERMANY).letterOf("Über"))
    }

    @Test
    fun `russian, and cyrillic in an english locale`() {
        assertEquals("П", letters(Locale.forLanguageTag("ru-RU")).letterOf("Почта"))
        assertEquals("П", letters(Locale.US).letterOf("Почта"))
        // A second locale adds its letters.
        assertEquals("П", letters(Locale.US, Locale.forLanguageTag("ru-RU")).letterOf("Почта"))
        assertEquals("A", letters(Locale.US, Locale.forLanguageTag("ru-RU")).letterOf("Amazon"))
    }

    @Test
    fun `japanese by kana row`() {
        val ja = letters(Locale.JAPAN)
        assertEquals("か", ja.letterOf("カメラ"))
        assertEquals("さ", ja.letterOf("しずく"))
        assertEquals("A", ja.letterOf("Amazon"))
    }

    @Test
    fun `chinese by pinyin`() {
        val zh = letters(Locale.SIMPLIFIED_CHINESE)
        assertEquals("D", zh.letterOf("地图"))
        assertEquals("W", zh.letterOf("微信"))
    }

    @Test
    fun `korean by initial consonant`() {
        assertEquals("ㅋ", letters(Locale.KOREA).letterOf("카메라"))
    }

    @Test
    fun `sorted as the drawer sorts, each letter is one run`() {
        for (locale in listOf(Locale.US, Locale.forLanguageTag("sv-SE"), Locale.GERMANY, Locale.JAPAN)) {
            val names = listOf("Zoom", "Éclair", "1Password", "Amazon", "Öffi", "Uber", "Åhléns", "eBay", "Østbanen", "😀 Faces", "Calendar", "カメラ", "Почта")
            val collator = android.icu.text.Collator.getInstance(locale).apply { strength = android.icu.text.Collator.PRIMARY }
            val index = letters(locale)
            val runs = names.sortedWith(collator).map(index::letterOf)
            val merged = runs.filterIndexed { i, l -> i == 0 || runs[i - 1] != l }
            assertEquals("$locale: $runs", merged.distinct(), merged)
        }
    }
}
