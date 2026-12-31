package com.povertykiller.runtime

/** Symbol-aware price-unit rules. Non-FX instruments require explicit MT5 contract metadata. */
object BodyInstrumentRules {
    private val currencies = setOf(
        "USD", "EUR", "GBP", "JPY", "CHF", "CAD", "AUD", "NZD", "CNY",
        "HKD", "SGD", "SEK", "NOK", "DKK", "PLN", "CZK", "HUF", "TRY",
        "MXN", "ZAR", "CNH", "ILS", "THB"
    )

    fun normalizedSymbol(raw: String): String =
        raw.trim().uppercase().replace("/", "").replace("_", "").replace("-", "").replace(".", "")

    /** Accepts common broker suffixes after a recognized six-letter FX pair. */
    fun isForexPair(raw: String): Boolean {
        val symbol = normalizedSymbol(raw)
        if (symbol.length < 6) return false
        val base = symbol.take(6)
        return base.take(3) in currencies && base.takeLast(3) in currencies &&
            base.take(3) != base.takeLast(3)
    }

    fun pipSize(raw: String, spec: BodyInstrumentSpec?): Double? {
        if (spec != null) return spec.pipSize.takeIf { spec.isValid() }
        if (!isForexPair(raw)) return null
        return if (normalizedSymbol(raw).take(6).endsWith("JPY")) 0.01 else 0.0001
    }
}
