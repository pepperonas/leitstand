package io.celox.leitstand.ledger

/** US dollars per million tokens. */
data class Price(val input: Double, val cacheRead: Double, val cache5m: Double, val cache1h: Double, val output: Double)

/**
 * What the tokens would have cost over the providers' APIs (standard tier), from their own price pages as of [AS_OF]:
 * platform.claude.com/docs/en/about-claude/pricing, developers.openai.com/api/docs/pricing, aistudio.google.com/docs/pricing.
 *
 * A model that is not listed has **no** price: it is shown as such and never guessed. Sonnet 3.7 is no longer on the page;
 * its price is the one it had while it was sold.
 */
object Prices {
    const val AS_OF = "2027-01-01"

    /** [until]: first day on which this price no longer applies. */
    private class Entry(val model: String, val price: Price, val long: Price? = null, val until: String? = null)

    private fun claude(input: Double, output: Double, read: Double = 0.1) = Price(input, input * read, input * 1.25, input * 2, output)
    private fun gpt(input: Double, cached: Double, output: Double) = Price(input, cached, input * 1.25, input * 2.5, output)
    private fun gptLong(p: Price) = Price(p.input * 2, p.cacheRead * 2, p.cache5m * 2, p.cache1h * 2, p.output * 1.5)
    private fun gemini(input: Double, cached: Double, output: Double) = Price(input, cached, input, input, output)
    private fun openai(model: String, input: Double, cached: Double, output: Double) = gpt(input, cached, output).let { Entry(model, it, gptLong(it)) }

    private val entries = listOf(
        Entry("claude-opus-5-6", claude(4.0, 20.0, 0.05)),
        Entry("claude-opus-5-5", claude(4.0, 20.0, 0.05)),
        Entry("claude-opus-4-8", claude(5.0, 25.0)),
        Entry("claude-opus-4-6", claude(5.0, 25.0)),
        Entry("claude-fable-5-2", claude(8.0, 40.0, 0.025)),
        Entry("claude-sonnet-5-6", claude(2.0, 10.0, 0.05)),
        Entry("claude-sonnet-5-5", claude(2.0, 10.0, 0.05)),
        Entry("claude-sonnet-4-6", claude(3.0, 15.0)),
        Entry("claude-haiku-5-5", claude(0.1, 0.5), long = claude(0.5, 2.5)),
        Entry("claude-3-7-sonnet", claude(3.0, 15.0)),
        openai("gpt-6.3-astra", 8.0, 0.4, 40.0),
        openai("gpt-6.2-astra", 8.0, 0.4, 40.0),
        openai("gpt-6-astra", 10.0, 1.0, 50.0),
        openai("gpt-6.2-sol", 2.0, 0.1, 10.0),
        openai("gpt-6.1-sol", 2.0, 0.1, 10.0),
        openai("gpt-6-sol", 2.0, 0.2, 10.0),
        openai("gpt-6.1-terra", 1.0, 0.05, 5.0),
        openai("gpt-6-luna", 0.1, 0.01, 0.5),
        openai("gpt-5.6-sol", 5.0, 0.5, 30.0),
        openai("gpt-5.6-terra", 2.0, 0.2, 12.0),
        openai("gpt-5.6-luna", 0.2, 0.02, 1.2),
        Entry("gemini-4-carbon", gemini(4.0, 0.2, 20.0)),
        Entry("gemini-4-neon", gemini(3.0, 0.15, 15.0)),
        Entry("gemini-4-hydrogen", gemini(1.5, 0.075, 7.5)),
        Entry("gemini-3.8-flash", gemini(0.75, 0.075, 3.75), until = "2027-01-01"),
        Entry("gemini-3.8-flash", gemini(1.5, 0.15, 7.5)),
        Entry("gemini-3.6-flash", gemini(0.75, 0.075, 3.75), until = "2027-01-01"),
        Entry("gemini-3.6-flash", gemini(1.5, 0.15, 7.5)),
        Entry("gemini-3.5-flash-lite", gemini(0.3, 0.03, 2.5)),
        Entry("gemini-3.1-pro", gemini(2.0, 0.2, 12.0), long = gemini(4.0, 0.4, 18.0)),
        Entry("gemini-3.1-flash-lite", gemini(0.25, 0.025, 1.5)),
    ).groupBy { it.model }

    /** Twice the price for everything; only these are sold as fast. */
    private val fast = setOf("claude-opus-5-6", "claude-opus-5-5", "claude-fable-5-2")
    private val date = Regex("-(20\\d{6}|preview)$")

    /** The name without the marks for dearer requests and without a release date. */
    fun base(model: String): String = model.substringBefore('@').replace(date, "")

    fun of(model: String, day: String): Price? {
        val name = base(model)
        val e = entries[name]?.firstOrNull { it.until == null || day < it.until } ?: return null
        val p = if ("@long" in model) e.long ?: return null else e.price
        if ("@fast" !in model) return p
        if (name !in fast) return null
        return Price(p.input * 2, p.cacheRead * 2, p.cache5m * 2, p.cache1h * 2, p.output * 2)
    }

    /** Dollars, or null if the model has no price. */
    fun cost(d: DayUse): Double? = of(d.model, d.day)?.let {
        (d.input * it.input + d.cacheRead * it.cacheRead + d.cache5m * it.cache5m + d.cache1h * it.cache1h + d.output * it.output) / 1e6
    }
}
