package io.celox.leitstand.update

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.math.BigInteger

class SemVerTest {

    private fun v(text: String) = SemVer.parse(text) ?: error("does not parse: $text")

    /** SemVer 2.0.0 §11, in ascending order. */
    private val chain = listOf(
        "1.0.0-alpha", "1.0.0-alpha.1", "1.0.0-alpha.beta", "1.0.0-beta",
        "1.0.0-beta.2", "1.0.0-beta.11", "1.0.0-rc.1", "1.0.0",
    )

    @Test
    fun `the precedence example of the specification holds pairwise`() {
        for (i in chain.indices) for (j in chain.indices) {
            val c = v(chain[i]).compareTo(v(chain[j]))
            val expected = i.compareTo(j)
            assertEquals("${chain[i]} vs ${chain[j]}", Integer.signum(expected), Integer.signum(c))
        }
    }

    @Test
    fun `core parts compare as numbers, not text`() {
        assertTrue(v("1.10.0") > v("1.9.1"))
        assertTrue(v("2.0.0") > v("1.99.99"))
        assertTrue(v("0.3.1") > v("0.3.0"))
        assertTrue(v("0.4.0") > v("0.3.99"))
    }

    @Test
    fun `build metadata does not count`() {
        assertEquals(0, v("1.0.0+build.1").compareTo(v("1.0.0+build.2")))
        assertEquals(0, v("1.0.0+abc").compareTo(v("1.0.0")))
        assertEquals(0, v("1.0.0-rc.1+x").compareTo(v("1.0.0-rc.1")))
        assertEquals(listOf("build", "1"), v("1.0.0+build.1").build)
        // equals and hashCode agree with compareTo: same version, whatever the build says.
        assertEquals(v("1.0.0+build.1"), v("1.0.0+build.2"))
        assertEquals(v("1.0.0+build.1").hashCode(), v("1.0.0").hashCode())
        assertEquals(1, setOf(v("1.0.0"), v("1.0.0+a"), v("v1.0.0+b")).size)
        assertTrue(v("1.0.0-rc.1") != v("1.0.0"))
    }

    @Test
    fun `a leading v is accepted, the rest is strict`() {
        assertEquals(v("1.2.3"), v("v1.2.3"))
        assertEquals(v("1.2.3"), v("V1.2.3"))
        assertEquals(listOf("rc", "1"), v("v1.2.3-rc.1").pre)
        assertNotNull(SemVer.parse("1.0.0-0A.is.legal"))
        assertNotNull(SemVer.parse("1.0.0-x-y-z.--"))
        assertNotNull(SemVer.parse("1.0.0+0.build.1-rc.10000aaa-kk-0.1"))
        assertNotNull(SemVer.parse("0.0.0"))
    }

    @Test
    fun `invalid versions do not parse`() {
        val invalid = listOf(
            "", "v", "V", "1", "1.2", "1.2.3.4", "01.2.3", "1.02.3", "1.2.03", "1.2.3-", "1.2.3-01",
            "1.2.3-rc.01", "1.2.3+", "1.2.3-+b", "1.2.3-a..b", "1.2.3+a..b", "1.2.3-a_b", "1.2.3 ", " 1.2.3",
            "1.2.3\n", "vv1.2.3", "-1.2.3", "1.-2.3", "a.b.c", "1.2.3-ä", "1.2.3+ä",
            // Non-ASCII digits: Char.isDigit would accept them.
            "١.٢.٣", "1.2.٣", "１.2.3",
        )
        for (s in invalid) assertNull("should not parse: '$s'", SemVer.parse(s))
    }

    @Test
    fun `huge numbers neither crash nor wrap`() {
        val huge = "99999999999999999999999999"
        val a = v("$huge.0.0")
        assertEquals(BigInteger(huge), a.major)
        assertTrue(a > v("9223372036854775807.0.0"))
        assertTrue(v("1.0.0-$huge") > v("1.0.0-9223372036854775807"))
        assertTrue(v("1.0.0-$huge") < v("1.0.0-alpha"))
        assertTrue(SemVer.isNewer("$huge.0.1", "$huge.0.0"))
    }

    @Test
    fun `pre-release and display`() {
        assertTrue(v("1.0.0-rc.1").isPreRelease)
        assertFalse(v("1.0.0+build").isPreRelease)
        assertEquals("1.0.0-rc.1", v("v1.0.0-rc.1+build.5").display())
        assertEquals("0.4.0", v("v0.4.0").display())
    }

    @Test
    fun `isNewer truth table`() {
        assertTrue(SemVer.isNewer("v0.4.0", "0.3.0"))
        assertTrue(SemVer.isNewer("1.0.0", "1.0.0-rc.1"))
        assertFalse(SemVer.isNewer("1.0.0-rc.1", "1.0.0"))
        assertFalse(SemVer.isNewer("0.3.0", "0.3.0"))
        assertFalse(SemVer.isNewer("0.3.0+b2", "0.3.0+b1"))
        assertFalse(SemVer.isNewer("0.2.9", "0.3.0"))
        assertFalse("unparsable candidate", SemVer.isNewer("Not Found", "0.3.0"))
        assertFalse("unparsable installed", SemVer.isNewer("0.4.0", "0.3"))
        assertFalse(SemVer.isNewer(null, "0.3.0"))
        assertFalse(SemVer.isNewer("0.4.0", null))
    }
}
