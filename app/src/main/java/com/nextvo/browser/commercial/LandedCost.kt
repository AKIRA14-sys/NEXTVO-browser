package com.nextvo.browser.commercial

/** Missing components remain unknown: totals are never presented as reliable zero-filled amounts. */
data class CostInput(val supplier: Double?, val supplierDelivery: Double?, val internationalFreight: Double?, val forwardingAndCustoms: Double?, val additional: Double? = 0.0, val units: Int = 1, val currency: String, val rateToDisplayCurrency: Double? = 1.0)
data class CostResult(val total: Double?, val perUnit: Double?, val missing: List<String>, val displayCurrency: String, val isEstimate: Boolean)
object LandedCost {
    fun calculate(input: CostInput, displayCurrency: String = input.currency): CostResult {
        val fields = listOf("Supplier price" to input.supplier, "Supplier delivery" to input.supplierDelivery, "International freight" to input.internationalFreight, "Forwarding/customs" to input.forwardingAndCustoms)
        val missing = fields.filter { it.second == null }.map { it.first }
        val rate = input.rateToDisplayCurrency
        val total = if (missing.isEmpty() && rate != null && rate > 0 && input.units > 0) (fields.sumOf { it.second!! } + (input.additional ?: 0.0)) * rate else null
        return CostResult(total, total?.div(input.units), missing + if (rate == null || rate <= 0) listOf("Exchange rate") else emptyList(), displayCurrency, isEstimate = true)
    }
}
