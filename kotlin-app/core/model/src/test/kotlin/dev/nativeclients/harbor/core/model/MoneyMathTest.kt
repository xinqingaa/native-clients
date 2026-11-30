package dev.nativeclients.harbor.core.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class MoneyMathTest {
    @Test
    fun parsesAndFormatsCentsExactly() {
        assertEquals(43_010L, MoneyMath.parseCentsOrNull("430.1"))
        assertEquals(43_000L, MoneyMath.parseCentsOrNull("430"))
        assertEquals("-0.05", MoneyMath.formatCents(-5L))
        assertEquals(Long.MIN_VALUE, MoneyMath.parseCentsOrNull(MoneyMath.formatCents(Long.MIN_VALUE)))
        assertEquals(Long.MAX_VALUE, MoneyMath.parseCentsOrNull(MoneyMath.formatCents(Long.MAX_VALUE)))
        assertNull(MoneyMath.parseCentsOrNull("1.001"))
        assertNull(MoneyMath.parseCentsOrNull("1e2"))
        assertNull(MoneyMath.parseCentsOrNull("92233720368547758.08"))
    }

    @Test
    fun appliesMinimumCommissionAndRoundsUpToTheCent() {
        assertEquals(0L, MoneyMath.commissionCents(0))
        assertEquals(100L, MoneyMath.commissionCents(10_000))
        assertEquals(102L, MoneyMath.commissionCents(340_000))
        assertEquals(103L, MoneyMath.commissionCents(340_001))
        assertEquals(340_102L, MoneyMath.estimatedTotalCents(OrderSide.BUY, 3_400, 100))
        assertEquals(339_898L, MoneyMath.estimatedTotalCents(OrderSide.SELL, 3_400, 100))
    }

    @Test
    fun countsOnlyWholeLotsThatFitAfterCommission() {
        assertEquals(0, MoneyMath.maxBuyQuantity(10_099, 100))
        assertEquals(100, MoneyMath.maxBuyQuantity(10_100, 100))
        assertEquals(200, MoneyMath.maxBuyQuantity(680_204, 3_400))
        assertEquals(100, MoneyMath.maxBuyQuantity(680_203, 3_400))
        assertEquals(50, MoneyMath.maxBuyQuantity(5_100, 100, lotSize = 50))
        assertEquals(0, MoneyMath.maxBuyQuantity(Long.MAX_VALUE, Long.MAX_VALUE))
    }
}
