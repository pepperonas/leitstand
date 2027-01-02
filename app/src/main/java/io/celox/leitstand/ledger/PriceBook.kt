package io.celox.leitstand.ledger

import org.json.JSONArray
import org.json.JSONObject

/** US dollars per million tokens. For OpenAI the cache writes are the 30-minute and the 12-hour ones. */
data class Price(val input: Double, val cacheRead: Double, val cache5m: Double, val cache1h: Double, val output: Double) {
    internal fun each(other: Price, f: (Double, Double) -> Double) =
        Price(f(input, other.input), f(cacheRead, other.cacheRead), f(cache5m, other.cache5m), f(cache1h, other.cache1h), f(output, other.output))
}

/** A price and the first day it held ([from] null: since the model was sold). It holds until the next one. */
data class PriceStep(val from: String?, val price: Price, val long: Price?, val fast: Price?)

/**
 * The dated prices of the models, as written by website/server/leitstand-prices.py (the format is described there).
 * [checked] is the day on which every provider's page had last been read.
 */
class PriceBook(val checked: String, val stamp: String, private val models: Map<String, List<PriceStep>>) {
    fun steps(model: String): List<PriceStep>? = models[model]

    /** A model this book lacks keeps what [older] knew. */
    fun over(older: PriceBook) = PriceBook(checked, stamp, older.models + models)

    companion object {
        const val MAX_CHARS = 400_000
        private const val MAX_MODELS = 2_000
        private const val MAX_STEPS = 200
        private val NAME = Regex("[a-z0-9][a-z0-9.\\-]{1,79}")
        private val DAY = Regex("20\\d\\d-(0[1-9]|1[0-2])-(0[1-9]|[12]\\d|3[01])")
        private val STAMP = Regex("20\\d\\d-\\d\\d-\\d\\dT\\d\\d:\\d\\d:\\d\\dZ")

        /** Null if anything in it is not as it should be: a half-right book would make wrong sums that look right. */
        fun parse(text: String): PriceBook? = if (text.length > MAX_CHARS) null else runCatching {
            val doc = JSONObject(text)
            require(doc.getString("format") == "leitstand-prices" && doc.getInt("version") == 1)
            val checked = doc.getJSONObject("checked").let { c -> c.keys().asSequence().map { c.getString(it) }.toList() }
            require(checked.isNotEmpty() && checked.all { STAMP.matches(it) })
            val raw = doc.getJSONObject("models")
            require(raw.length() in 1..MAX_MODELS)
            val models = raw.keys().asSequence().associateWith { name ->
                require(NAME.matches(name))
                steps(raw.getJSONArray(name))
            }
            PriceBook(checked.min().take(10), checked.min(), models)
        }.getOrNull()

        private fun steps(a: JSONArray): List<PriceStep> {
            require(a.length() in 1..MAX_STEPS)
            val steps = (0 until a.length()).map { i ->
                val s = a.getJSONObject(i)
                val from = if (s.isNull("from")) null else s.getString("from")
                require((from == null) == (i == 0) && (from == null || DAY.matches(from)))
                PriceStep(from, price(s.getJSONArray("price")), s.optJSONObject("long")?.let { price(it.getJSONArray("price")) }, s.optJSONArray("fast")?.let(::price))
            }
            require(steps.drop(1).zipWithNext().all { (a, b) -> a.from!! < b.from!! })
            return steps
        }

        private fun price(a: JSONArray): Price {
            require(a.length() == 5)
            val v = (0 until 5).map { (a.get(it) as Number).toDouble() }
            require(v.all { it.isFinite() && it in 0.0..2_000.0 } && v[0] > 0 && v[4] > 0)
            return Price(v[0], v[1], v[2], v[3], v[4])
        }
    }
}
