package art.calebstew.launcher

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Android lint's HardcodedText only looks at XML layouts, and there is no built-in check for
 * Compose. This catches the common ways a hard-coded English string reaches the screen in
 * Kotlin: `Text("…")`, accessibility labels, toasts, settings titles and menu actions. User
 * visible text belongs in res/values/strings.xml (see issue #23).
 *
 * It's a heuristic over the source, not a parser: it only flags a string literal containing a
 * letter (once `$name` / `${…}` templates are removed) passed straight to one of those APIs.
 */
class HardcodedTextTest {
    @Test
    fun `no hard-coded user-visible strings in Kotlin sources`() {
        val root = File("src/main/kotlin")
        assertTrue("run from the app module: ${root.absolutePath} missing", root.isDirectory)
        val found = root.walkTopDown()
            .filter { it.isFile && it.extension == "kt" }
            .flatMap { file -> findHardcodedText(file.readText()).map { "${file.relativeTo(root)}:$it" } }
            .toList()
        assertTrue(
            "Hard-coded UI text; move it to res/values/strings.xml and use stringResource():\n" +
                found.joinToString("\n"),
            found.isEmpty(),
        )
    }

    @Test
    fun `the check catches the usual forms`() {
        val source = """
            Text("Widgets")
            Text(
                "No widgets available",
                style = x,
            )
            Text(text = "Hi")
            Text(if (empty) "None" else other)
            Icon(painter, contentDescription = "Back")
            Modifier.clickable(onClickLabel = "Open", role = Role.Button)
            Modifier.semantics { paneTitle = "Apps" }
            Toast.makeText(context, "Couldn't add", Toast.LENGTH_SHORT)
            IconMenuAction("Remove") { }
            LinkItem(title = "Calendar", summary = "Allowed")
            LinkItem("Default home app", onClick = open)
        """.trimIndent()
        assertEquals(listOf(1, 3, 6, 7, 8, 9, 10, 11, 12, 13, 13, 14), findHardcodedText(source).map { it.substringBefore(':').toInt() })
    }

    @Test
    fun `the check allows resources, templates, keys and comments`() {
        val source = """
            Text(stringResource(R.string.widgets))
            Text(" ${'$'}time", style = style)
            Text(" ")
            Text(label)
            item(key = "calendar-access") { }
            val alpha by animateFloatAsState(1f, label = "removeAlpha")
            Log.w(TAG, "couldn't add")
            // Text("Commented out")
            /* contentDescription = "Also commented out" */
        """.trimIndent()
        assertEquals(emptyList<String>(), findHardcodedText(source))
    }

    private companion object {
        /** A Kotlin string literal on one line. */
        const val LITERAL = """"(?:[^"\\\n]|\\.)*""""

        /** Calls and assignments whose string argument is shown to the user. */
        val PATTERNS = listOf(
            Regex("""\bText\(\s*(?:text\s*=\s*)?(?:if\s*\([^)]*\)\s*)?($LITERAL)"""),
            Regex("""\b(?:contentDescription|onClickLabel|onLongClickLabel|paneTitle|stateDescription|title|summary)\s*=\s*($LITERAL)"""),
            Regex("""\bToast\.makeText\([^,]+,\s*($LITERAL)"""),
            Regex("""\b(?:IconMenuAction|toast|section|LinkItem|SwitchItem)\(\s*($LITERAL)"""),
        )

        val TEMPLATE = Regex("""\$\{[^}]*}|\$\w+""")
        val COMMENT = Regex("""//[^\n]*|/\*.*?\*/""", RegexOption.DOT_MATCHES_ALL)

        /** "line: literal" for each hard-coded string in [source]. */
        fun findHardcodedText(source: String): List<String> {
            // Blank out comments, keeping line breaks so line numbers still match. (A "//"
            // inside a string literal, e.g. a URL, also gets blanked; that only hides text.)
            val code = COMMENT.replace(source) { m -> m.value.replace(Regex("[^\n]"), " ") }
            return PATTERNS
                .flatMap { pattern -> pattern.findAll(code).map { it.groups[1]!! } }
                .filter { literal -> TEMPLATE.replace(literal.value, "").any(Char::isLetter) }
                .sortedBy { it.range.first }
                .map { literal -> "${code.substring(0, literal.range.first).count { it == '\n' } + 1}: ${literal.value}" }
        }
    }
}
