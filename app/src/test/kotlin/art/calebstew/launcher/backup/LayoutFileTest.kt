package art.calebstew.launcher.backup

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class LayoutFileTest {
    @Test
    fun `contents round-trip with their types`() {
        val contents = LayoutFile.Contents(
            layout = "{\"container\":\"Dock\"}\n{\"line\":2}",
            mainUser = 0,
            prefs = mapOf(
                "settings" to mapOf(
                    "grid" to "G5x6",
                    "themed_icons" to true,
                    "count" to 3,
                    "blocked_suggestions" to setOf("com.b", "com.a"),
                    "scale" to 1.25f,
                ),
                // A coordinate's bits: must come back as a long, not an int or a double.
                "glance" to mapOf("location_lat" to 51.5.toRawBits(), "small_long" to 4L),
            ),
        )
        val back = LayoutFile.decode(LayoutFile.encode(contents))
        assertEquals(contents, back)
        assertEquals(java.lang.Long::class.java, back!!.prefs.getValue("glance").getValue("small_long")::class.javaObjectType)
    }

    @Test
    fun `the install that wrote a file round-trips, and is unknown when absent`() {
        val contents = LayoutFile.Contents("", 0, emptyMap(), install = "abc-123")
        assertEquals("abc-123", LayoutFile.decode(LayoutFile.encode(contents))!!.install)
        assertNull(LayoutFile.decode("""{"format":"hearth-layout","version":1,"layout":""}""")!!.install)
        assertNull(LayoutFile.decode("""{"format":"hearth-layout","version":1,"layout":"","install":5}""")!!.install)
    }

    @Test
    fun `a missing main profile serial stays unknown`() {
        assertNull(LayoutFile.decode(LayoutFile.encode(LayoutFile.Contents("", null, emptyMap())))!!.mainUser)
    }

    @Test
    fun `anything else isn't read`() {
        assertNull(LayoutFile.decode("not json"))
        assertNull(LayoutFile.decode("{}"))
        assertNull(LayoutFile.decode("""{"format":"hearth-layout","version":2,"layout":""}"""))
        assertNull(LayoutFile.decode("""{"format":"other","version":1,"layout":""}"""))
        assertNull(LayoutFile.decode("""{"format":"hearth-layout","version":1}"""))
    }

    @Test
    fun `values of the wrong type are left out`() {
        val text = """{"format":"hearth-layout","version":1,"layout":"","prefs":{"settings":{
            "a":{"type":"boolean","value":"yes"},"b":{"type":"int","value":2},"c":{"type":"mystery","value":1},"d":7}}}"""
        assertEquals(mapOf("settings" to mapOf("b" to 2)), LayoutFile.decode(text)!!.prefs)
    }
}
