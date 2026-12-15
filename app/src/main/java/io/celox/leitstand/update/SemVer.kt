package io.celox.leitstand.update

import java.math.BigInteger

/**
 * A version after Semantic Versioning 2.0.0 (https://semver.org/spec/v2.0.0.html), with its full
 * precedence: core parts numerically, a pre-release below the same version without one, pre-release
 * identifiers field by field (numeric below alphanumeric, numeric by value), build metadata ignored.
 *
 * Numbers are [BigInteger]: the grammar puts no bound on them, and a hostile `latest.json` must not
 * crash or wrap the comparison. [compareTo], [equals] and [hashCode] all ignore [build], so a
 * set or map never holds the same version twice.
 */
data class SemVer(
    val major: BigInteger,
    val minor: BigInteger,
    val patch: BigInteger,
    val pre: List<String> = emptyList(),
    val build: List<String> = emptyList(),
) : Comparable<SemVer> {

    val isPreRelease: Boolean get() = pre.isNotEmpty()

    /** For text the user reads: no leading `v`, no build metadata. */
    fun display(): String = "$major.$minor.$patch" + if (pre.isEmpty()) "" else "-" + pre.joinToString(".")

    override fun equals(other: Any?): Boolean =
        other is SemVer && major == other.major && minor == other.minor && patch == other.patch && pre == other.pre

    override fun hashCode(): Int = listOf(major, minor, patch, pre).hashCode()

    override fun compareTo(other: SemVer): Int {
        major.compareTo(other.major).let { if (it != 0) return it }
        minor.compareTo(other.minor).let { if (it != 0) return it }
        patch.compareTo(other.patch).let { if (it != 0) return it }
        // A version without pre-release ranks above one with.
        if (pre.isEmpty() || other.pre.isEmpty()) return other.pre.size.compareTo(0) - pre.size.compareTo(0)
        for (i in 0 until minOf(pre.size, other.pre.size)) {
            val c = compareIdentifier(pre[i], other.pre[i])
            if (c != 0) return c
        }
        return pre.size.compareTo(other.pre.size)
    }

    companion object {
        /**
         * Parses [text] strictly; one leading `v` or `V` is allowed (release tags), nothing else
         * around it — no whitespace, no leading zeros, no empty identifiers. Null when invalid.
         * Hand-written rather than a regex: linear, no backtracking, ASCII digits only.
         */
        fun parse(text: String?): SemVer? {
            if (text == null) return null
            var s: String = text
            if (s.startsWith('v') || s.startsWith('V')) s = s.substring(1)
            val plus = s.indexOf('+')
            val build = if (plus >= 0) identifiers(s.substring(plus + 1), numericRule = false) ?: return null else emptyList()
            if (plus >= 0) s = s.substring(0, plus)
            val dash = s.indexOf('-')
            val pre = if (dash >= 0) identifiers(s.substring(dash + 1), numericRule = true) ?: return null else emptyList()
            if (dash >= 0) s = s.substring(0, dash)
            val core = s.split('.')
            if (core.size != 3 || core.any { !isNumber(it) }) return null
            return SemVer(BigInteger(core[0]), BigInteger(core[1]), BigInteger(core[2]), pre, build)
        }

        /** True only when both parse and [candidate] ranks above [installed]. */
        fun isNewer(candidate: String?, installed: String?): Boolean {
            val a = parse(candidate) ?: return false
            val b = parse(installed) ?: return false
            return a > b
        }

        private fun isAsciiDigit(c: Char) = c in '0'..'9'
        private fun isIdentChar(c: Char) = isAsciiDigit(c) || c in 'A'..'Z' || c in 'a'..'z' || c == '-'

        /** A numeric part: ASCII digits, no leading zero (except "0" itself). */
        private fun isNumber(s: String) = s.isNotEmpty() && s.all(::isAsciiDigit) && (s.length == 1 || s[0] != '0')

        /** Dot-separated, non-empty `[0-9A-Za-z-]+`; pre-release identifiers made of digits must not have leading zeros. */
        private fun identifiers(s: String, numericRule: Boolean): List<String>? {
            val parts = s.split('.')
            for (p in parts) {
                if (p.isEmpty() || !p.all(::isIdentChar)) return null
                if (numericRule && p.all(::isAsciiDigit) && !isNumber(p)) return null
            }
            return parts
        }

        private fun compareIdentifier(a: String, b: String): Int {
            val an = a.all(::isAsciiDigit)
            val bn = b.all(::isAsciiDigit)
            return when {
                an && bn -> BigInteger(a).compareTo(BigInteger(b))
                an -> -1
                bn -> 1
                else -> a.compareTo(b) // ASCII order
            }
        }
    }
}
