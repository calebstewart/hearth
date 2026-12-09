package art.calebstew.launcher.notifications

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NotificationDotsTest {
    private fun posted(
        owner: String,
        preview: String = owner,
        ongoing: Boolean = false,
        groupSummary: Boolean = false,
        canShowBadge: Boolean = true,
        hasContent: Boolean = true,
        number: Int = 0,
        postTime: Long = 0,
    ) = PostedNotification(owner, ongoing, groupSummary, canShowBadge, hasContent, number, postTime, preview)

    @Test
    fun `no notifications, no dots`() {
        assertEquals(emptyMap<String, Dot<String>>(), collectDots(emptyList<PostedNotification<String, String>>()))
    }

    @Test
    fun `counts notifications per owner`() {
        val dots = collectDots(listOf(posted("mail"), posted("mail"), posted("chat")))
        assertEquals(2, dots.getValue("mail").count)
        assertEquals(1, dots.getValue("chat").count)
    }

    @Test
    fun `skips ongoing, group summaries, blocked channels and empty notifications`() {
        assertFalse(posted("a", ongoing = true).showsDot())
        assertFalse(posted("a", groupSummary = true).showsDot())
        assertFalse(posted("a", canShowBadge = false).showsDot())
        assertFalse(posted("a", hasContent = false).showsDot())
        assertTrue(posted("a").showsDot())

        val dots = collectDots(
            listOf(
                posted("music", ongoing = true),
                posted("chat", groupSummary = true),
                posted("chat"),
                posted("chat"),
                posted("ads", canShowBadge = false),
            ),
        )
        assertEquals(setOf("chat"), dots.keys)
        // The summary isn't counted on top of its children.
        assertEquals(2, dots.getValue("chat").count)
    }

    @Test
    fun `uses the notification number when set`() {
        val dots = collectDots(listOf(posted("mail", number = 5), posted("mail", number = 0)))
        assertEquals(6, dots.getValue("mail").count)
    }

    @Test
    fun `count is capped`() {
        assertEquals(999, collectDots(listOf(posted("a", number = 5000))).getValue("a").count)
        // Huge app-supplied numbers don't overflow the sum.
        val huge = listOf(posted("a", number = Int.MAX_VALUE), posted("a", number = Int.MAX_VALUE))
        assertEquals(999, collectDots(huge).getValue("a").count)
    }

    @Test
    fun `latest is the most recently posted qualifying notification`() {
        val dots = collectDots(
            listOf(
                posted("chat", preview = "old", postTime = 1),
                posted("chat", preview = "new", postTime = 3),
                posted("chat", preview = "summary", postTime = 4, groupSummary = true),
                posted("chat", preview = "middle", postTime = 2),
            ),
        )
        assertEquals("new", dots.getValue("chat").latest)
        assertEquals(listOf("new", "middle", "old"), dots.getValue("chat").recent)
        assertEquals(0, dots.getValue("chat").more)
    }

    @Test
    fun `the menu lists the newest few, the rest as more`() {
        val posted = (1..8).map { posted("chat", preview = "n$it", postTime = it.toLong()) } +
            posted("chat", preview = "ongoing", postTime = 99, ongoing = true) +
            posted("mail", preview = "mail", postTime = 50)
        val chat = collectDots(posted.shuffled(java.util.Random(1))).getValue("chat")
        assertEquals(listOf("n8", "n7", "n6", "n5", "n4"), chat.recent)
        assertEquals(MAX_SHOWN, chat.recent.size)
        assertEquals(3, chat.more)
        // The count still weighs every notification.
        assertEquals(8, chat.count)
    }

    @Test
    fun `same-time notifications keep their order`() {
        val dots = collectDots(listOf(posted("a", preview = "first"), posted("a", preview = "second")))
        assertEquals(listOf("first", "second"), dots.getValue("a").recent)
    }

    @Test
    fun `first text skips missing and blank extras`() {
        assertEquals("", firstText())
        assertEquals("", firstText(null, "  ", ""))
        assertEquals("Hi", firstText(null, " Hi \n", "later"))
        // Any CharSequence, not only String (apps mostly post spanned text), read as plain text.
        assertEquals("Builder", firstText(StringBuilder("Builder")))
    }

    @Test
    fun `a folder's dot sums its apps' dots, each app once`() {
        val dots = collectDots(listOf(posted("mail"), posted("mail"), posted("chat", number = 3)))
        assertEquals(5, folderDotCount(listOf("mail", "chat", "maps"), dots))
        // The same app twice (it shouldn't be, but stored layouts can hold anything).
        assertEquals(2, folderDotCount(listOf("mail", "mail"), dots))
        assertEquals(0, folderDotCount(listOf("maps", "notes"), dots))
        assertEquals(0, folderDotCount(emptyList(), dots))
        val many = collectDots(listOf(posted("a", number = 900), posted("b", number = 900)))
        assertEquals(999, folderDotCount(listOf("a", "b"), many))
    }

    @Test
    fun `the personal profile's notifications are never redacted`() {
        for (visibility in listOf(PUBLIC, PRIVATE, SECRET)) {
            for (hasPublic in listOf(false, true)) {
                assertEquals(Redaction.NONE, menuRedaction(otherProfile = false, visibility, hasPublic))
            }
        }
    }

    @Test
    fun `another profile's notifications follow their visibility`() {
        assertEquals(Redaction.NONE, menuRedaction(otherProfile = true, PUBLIC, hasPublicVersion = false))
        assertEquals(Redaction.PUBLIC_VERSION, menuRedaction(otherProfile = true, PRIVATE, hasPublicVersion = true))
        assertEquals(Redaction.HIDDEN, menuRedaction(otherProfile = true, PRIVATE, hasPublicVersion = false))
        // Secret: not even the public version.
        assertEquals(Redaction.HIDDEN, menuRedaction(otherProfile = true, SECRET, hasPublicVersion = true))
        assertEquals(Redaction.HIDDEN, menuRedaction(otherProfile = true, SECRET, hasPublicVersion = false))
    }

    private companion object {
        // Notification.VISIBILITY_*
        const val PUBLIC = 1
        const val PRIVATE = 0
        const val SECRET = -1
    }
}
