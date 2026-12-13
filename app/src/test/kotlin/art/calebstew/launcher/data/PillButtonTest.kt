package art.calebstew.launcher.data

import android.content.ComponentName
import art.calebstew.launcher.data.PillButtonKind.App
import art.calebstew.launcher.data.PillButtonKind.Lens
import art.calebstew.launcher.data.PillButtonKind.Voice
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** The search pill's configurable button (#126): which buttons show, and how the app is stored. */
@RunWith(RobolectricTestRunner::class)
class PillButtonTest {
    @Test
    fun `each choice shows its buttons, only those that are there`() {
        // Everything there.
        assertEquals(listOf(Voice, Lens), pillButtons(PillButton.VoiceAndLens, voice = true, lens = true, app = true))
        assertEquals(listOf(Voice), pillButtons(PillButton.Voice, voice = true, lens = true, app = true))
        assertEquals(listOf(Lens), pillButtons(PillButton.Lens, voice = true, lens = true, app = true))
        assertEquals(listOf(App), pillButtons(PillButton.App, voice = true, lens = true, app = true))
        assertEquals(emptyList<PillButtonKind>(), pillButtons(PillButton.None, voice = true, lens = true, app = true))

        // What isn't there doesn't show; a choice that doesn't resolve shows nothing, as None.
        assertEquals(listOf(Lens), pillButtons(PillButton.VoiceAndLens, voice = false, lens = true, app = false))
        assertEquals(emptyList<PillButtonKind>(), pillButtons(PillButton.Voice, voice = false, lens = true, app = true))
        assertEquals(emptyList<PillButtonKind>(), pillButtons(PillButton.Lens, voice = true, lens = false, app = true))
        assertEquals(emptyList<PillButtonKind>(), pillButtons(PillButton.App, voice = true, lens = true, app = false))
    }

    @Test
    fun `the default keeps the mic and Lens, and unknown values fall back to it`() {
        assertEquals(PillButton.VoiceAndLens, PillButton.Default)
        assertEquals(PillButton.Default, PillButton.of(null))
        assertEquals(PillButton.Default, PillButton.of("something newer"))
        PillButton.entries.forEach { assertEquals(it, PillButton.of(it.key)) }
    }

    @Test
    fun `the app is stored as component and profile serial`() {
        val app = PillApp(ComponentName("com.example.maps", "com.example.maps.Main"), 10)
        assertEquals("com.example.maps/com.example.maps.Main#10", app.key)
        assertEquals(app, PillApp.parse(app.key))
        assertNull(PillApp.parse(null))
        assertNull(PillApp.parse("com.example.maps/com.example.maps.Main"))
        assertNull(PillApp.parse("com.example.maps/.Main#work"))
        assertNull(PillApp.parse("com.example.maps#0"))
        assertNull(PillApp.parse("#0"))
    }

    @Test
    fun `an import maps the main profile, keeps others and drops what can't be here`() {
        val main = "com.example.maps/com.example.maps.Main#0"
        val work = "com.example.slack/com.example.slack.Main#10"
        // Written where the main profile was 0; here it is 7.
        assertEquals("com.example.maps/com.example.maps.Main#7", PillApp.adopt(main, from = 0, to = 7))
        assertEquals(work, PillApp.adopt(work, from = 0, to = 7))
        // What was 7 there can't be ours.
        assertNull(PillApp.adopt("com.example.notes/com.example.notes.Main#7", from = 0, to = 7))
        // Unreadable.
        assertNull(PillApp.adopt("garbage", from = 0, to = 7))
        // The same device: unchanged.
        assertEquals(main, PillApp.adopt(main, from = 0, to = 0))
    }
}
