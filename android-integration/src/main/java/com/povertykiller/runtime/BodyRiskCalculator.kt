package com.povertykiller.runtime

/**
 * Calculates worst-case planned stop risk using broker tick value in account currency
 * per one lot and the exact volume already configured in MT5. No volume is substituted.
 */
object BodyRiskCalculator {
    fun riskPercent(input: BodyMarketEvidence, stopPips: Double): Double? {
        val spec = input.instrumentSpec ?: return null
        if (!spec.isValid() || !input.accountEquity.isFinite() || input.accountEquity <= 0.0 ||
            !input.configuredVolume.isFinite() || input.configuredVolume <= 0.0 ||
            !stopPips.isFinite() || stopPips <= 0.0
        ) return null
        val stopPriceDistance = stopPips * spec.pipSize
        val ticks = stopPriceDistance / spec.tickSize
        val riskAccountCurrency = ticks * spec.tickValue * input.configuredVolume
        if (!riskAccountCurrency.isFinite() || riskAccountCurrency <= 0.0) return null
        val percent = riskAccountCurrency / input.accountEquity * 100.0
        return percent.takeIf { it.isFinite() && it > 0.0 }
    }
}
