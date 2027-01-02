package io.celox.leitstand.ledger

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * What the tokens would have cost over the providers' APIs (standard tier). Every day counts with the price that held on it.
 *
 * The book comes with the app (resources/prices.json) and is renewed by [PriceSync]. A model that is not in it has **no**
 * price: it is shown as such and never guessed.
 */
object Prices {
    /** The book this version of the app was built with. */
    val builtIn: PriceBook by lazy {
        requireNotNull(Prices::class.java.getResourceAsStream("/prices.json")?.use { PriceBook.parse(it.readBytes().decodeToString()) }) { "prices.json" }
    }
    private val current by lazy { MutableStateFlow(builtIn) }
    val book: StateFlow<PriceBook> get() = current.asStateFlow()

    /** Takes [new] if it was checked later than the one in use. */
    fun renew(new: PriceBook): Boolean {
        if (new.stamp <= current.value.stamp) return false
        current.value = new.over(builtIn)
        return true
    }

    internal fun reset() { current.value = builtIn }

    private val date = Regex("-(20\\d{6}|preview)$")

    /** The name without the marks for dearer requests and without a release date. */
    fun base(model: String): String = model.substringBefore('@').replace(date, "")

    /**
     * "@long" only says that the prompt was a long one: without a surcharge (any more) the plain price holds. "@fast" is
     * bought on purpose, so without a price for it there is none.
     */
    fun of(model: String, day: String): Price? {
        val s = current.value.steps(base(model))?.last { it.from == null || it.from <= day } ?: return null
        val p = if ("@long" in model) s.long ?: s.price else s.price
        if ("@fast" !in model) return p
        val fast = s.fast ?: return null
        return if (p === s.price) fast else p.each(s.price) { a, b -> if (b > 0) a / b else 1.0 }.each(fast) { a, b -> a * b }
    }

    /** Dollars, or null if the model has no price. */
    fun cost(d: DayUse): Double? = of(d.model, d.day)?.let {
        (d.input * it.input + d.cacheRead * it.cacheRead + d.cache5m * it.cache5m + d.cache1h * it.cache1h + d.output * it.output) / 1e6
    }
}
