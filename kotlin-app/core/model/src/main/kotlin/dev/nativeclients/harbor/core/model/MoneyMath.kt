package dev.nativeclients.harbor.core.model

import kotlin.math.abs

object MoneyMath {
    private val decimal = Regex("([+-]?[0-9]+)(?:\\.([0-9]{1,2}))?")

    fun parseCentsOrNull(text: String): Long? {
        val match = decimal.matchEntire(text.trim()) ?: return null
        val (whole, fraction) = match.destructured
        return (whole + fraction.padEnd(2, '0')).toLongOrNull()
    }

    fun formatCents(cents: Long): String {
        val sign = if (cents < 0) "-" else ""
        val whole = abs(cents / 100)
        val fraction = abs(cents % 100).toString().padStart(2, '0')
        return "$sign$whole.$fraction"
    }

    fun commissionCents(notionalCents: Long): Long {
        require(notionalCents >= 0)
        if (notionalCents == 0L) return 0L
        val whole = notionalCents / 10_000 * 3
        val remainder = notionalCents % 10_000 * 3
        return maxOf(100L, whole + (remainder + 9_999) / 10_000)
    }

    fun notionalCents(priceCents: Long, quantity: Long): Long {
        require(priceCents >= 0 && quantity >= 0)
        return Math.multiplyExact(priceCents, quantity)
    }

    fun estimatedTotalCents(side: OrderSide, priceCents: Long, quantity: Long): Long {
        val notional = notionalCents(priceCents, quantity)
        val commission = commissionCents(notional)
        return when (side) {
            OrderSide.BUY -> Math.addExact(notional, commission)
            OrderSide.SELL -> notional - commission
        }
    }

    fun maxBuyQuantity(availableCashCents: Long, priceCents: Long, lotSize: Int = 100): Int {
        require(lotSize > 0)
        if (availableCashCents <= 0 || priceCents <= 0) return 0

        var affordableLots = 0L
        var upperLots = minOf(availableCashCents / priceCents, Int.MAX_VALUE.toLong()) / lotSize
        while (affordableLots < upperLots) {
            val lots = (affordableLots + upperLots + 1) / 2
            val notional = priceCents * (lots * lotSize)
            if (commissionCents(notional) <= availableCashCents - notional) {
                affordableLots = lots
            } else {
                upperLots = lots - 1
            }
        }
        return (affordableLots * lotSize).toInt()
    }
}
