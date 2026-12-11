package io.hyperswitch.demoapp.core

import java.math.BigDecimal
import java.text.NumberFormat
import java.util.Currency
import java.util.Locale

data class Money(val minorUnits: Long, val currency: String) {

    fun format(locale: Locale = Locale.getDefault()): String {
        val currency = Currency.getInstance(currency)
        val major = BigDecimal.valueOf(minorUnits).movePointLeft(currency.defaultFractionDigits.coerceAtLeast(0))
        return NumberFormat.getCurrencyInstance(locale).apply { this.currency = currency }.format(major)
    }
}
