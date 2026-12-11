package art.calebstew.launcher.search

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.util.Locale

class CalculatorTest {
    private val us = Locale.US
    private val de = Locale.GERMANY
    private val fr = Locale.FRANCE

    private fun eval(q: String, locale: Locale = us) = Calculator.evaluate(q, locale)
    private fun result(q: String, locale: Locale = us) = Calculator.result(q, locale)

    @Test
    fun `basic arithmetic and precedence`() {
        assertEquals(5.0, eval("2+3")!!, 0.0)
        assertEquals(14.0, eval("2 + 3 * 4")!!, 0.0)
        assertEquals(20.0, eval("(2 + 3) * 4")!!, 0.0)
        assertEquals(2.5, eval("10 / 4")!!, 0.0)
        assertEquals(-1.0, eval("2 - 3")!!, 0.0)
        assertEquals(1.0, eval("10 - 4 - 5")!!, 0.0) // left-associative
        assertEquals(1.0, eval("8 / 4 / 2")!!, 0.0)
    }

    @Test
    fun `powers are right-associative and bind tighter than a sign`() {
        assertEquals(1024.0, eval("2^10")!!, 0.0)
        assertEquals(512.0, eval("2^3^2")!!, 0.0)
        assertEquals(-4.0, eval("-2^2")!!, 0.0)
        assertEquals(4.0, eval("(-2)^2")!!, 0.0)
        assertEquals(0.5, eval("2^-1")!!, 0.0)
    }

    @Test
    fun `percent divides by a hundred`() {
        assertEquals(0.5, eval("50%")!!, 0.0)
        assertEquals(10.0, eval("50% * 20")!!, 1e-12)
        assertEquals(200.1, eval("200 + 10%")!!, 1e-12)
    }

    @Test
    fun `signs, decimals and alternative operator symbols`() {
        assertEquals(-1.0, eval("-3 + 2")!!, 0.0)
        assertEquals(5.0, eval("+2 + 3")!!, 0.0)
        assertEquals(1.0, eval(".5 + .5")!!, 0.0)
        assertEquals(6.0, eval("2 × 3")!!, 0.0)
        assertEquals(2.0, eval("6 ÷ 3")!!, 0.0)
        assertEquals(1.0, eval("3 − 2")!!, 0.0)
        assertEquals(5.0, eval("2--3")!!, 0.0)
    }

    @Test
    fun `plain numbers and other searches are not expressions`() {
        for (q in listOf("2024", "-5", "+5", "(3)", "3.5", "", "  ", "chrome", "2 apps", "1 555 1234", "+1 555 1234", "Spotify+", "x+1")) {
            assertNull(q, eval(q))
        }
    }

    @Test
    fun `phone numbers and dates are not expressions`() {
        val shapes = listOf(
            "555-1234", "555/1234", "+1-555-123-4567", "1-800-555-1234", "555-123-4567", "+1 555 123 4567",
            "2024-12-10", "10-12-2024", "12/10/2024", "2024/12/10", "1/2/3", "10-4-5",
            "12/10", "10/12", "31/12", "01/05", "2024-12", "2024/01",
        )
        for (q in shapes) {
            assertNull(q, eval(q))
            assertNull(q, result(q))
        }
    }

    @Test
    fun `sums that only resemble phone numbers or dates still work`() {
        assertEquals(3.0, eval("12/4")!!, 0.0)
        assertEquals(2.0, eval("5-3")!!, 0.0)
        assertEquals(14.0, eval("2*(3+4)")!!, 0.0)
        assertEquals(8.0, eval("10 - 2")!!, 0.0)
        assertEquals(95.0, eval("100-5")!!, 0.0)
        assertEquals(0.5, eval("1/2")!!, 0.0)
        assertEquals(2.0, eval("50/25")!!, 0.0) // not a day and month
        assertEquals(2.0, eval("40/20")!!, 0.0) // nor is this
        assertEquals(2014.0, eval("2024-10*1")!!, 0.0) // another operator: a sum
        assertEquals(4.0, eval("8/4*2")!!, 0.0)
        assertEquals(1.2, eval("12 / 10")!!, 1e-12) // spaces make it a sum
        assertEquals(-679.0, eval("555 - 1234")!!, 0.0)
        assertEquals(2002.0, eval("2024 - 12 - 10")!!, 0.0)
        assertEquals(2012.0, eval("2024-12.5+0.5")!!, 0.0)
        assertEquals(-1.0, eval("+2-3")!!, 0.0)
        assertEquals(750.0, eval("1000-250")!!, 0.0) // the second number is too short for a phone number
        assertEquals(2.0, eval("250/125")!!, 0.0)
        assertEquals(1488.0, eval("1500-12")!!, 0.0) // not a year
    }

    @Test
    fun `malformed expressions give nothing`() {
        for (q in listOf("2+", "*2", "(2+3", "2+3)", "2..3+1", "1.2.3+1", "2(3)", "()", "2 3 + 1", "1e5+1", "1,000+1", ".+1", "%")) {
            assertNull(q, eval(q))
        }
    }

    @Test
    fun `division by zero and overflow give nothing`() {
        assertNull(eval("1/0"))
        assertNull(eval("1/(2-2)"))
        assertNull(eval("10^400"))
        assertNull(eval("1" + "0".repeat(300) + "*1" + "0".repeat(300)))
    }

    @Test
    fun `very long or deeply nested input is refused`() {
        assertNull(eval("1+" + "1+".repeat(Calculator.MAX_LENGTH)))
        assertNull(eval("(".repeat(60) + "1+1" + ")".repeat(60)))
        assertEquals(2.0, eval("(".repeat(10) + "1+1" + ")".repeat(10))!!, 0.0)
    }

    @Test
    fun `locale decimal separator`() {
        assertEquals(3.5, eval("1,5 + 2", de)!!, 0.0)
        assertEquals(3.5, eval("1,5 + 2", fr)!!, 0.0)
        // Where '.' groups digits it isn't a decimal point; plain '.' still is in French.
        assertNull(eval("1.5 + 2", de))
        assertEquals(3.5, eval("1.5 + 2", fr)!!, 0.0)
        // In English ',' is not a decimal point.
        assertNull(eval("1,5 + 2", us))
    }

    @Test
    fun `results are rounded and formatted for the locale`() {
        assertEquals("0.3", result("0.1 + 0.2"))
        assertEquals("0,3", result("0,1 + 0,2", de))
        assertEquals("0.333333333333", result("1/3"))
        assertEquals("1000000", result("1000*1000"))
        assertEquals("-1", result("2-3"))
        assertEquals("0", result("2-2"))
        assertEquals("1E20", result("10^20"))
        assertEquals("1E-10", result("10^-10"))
    }
}
