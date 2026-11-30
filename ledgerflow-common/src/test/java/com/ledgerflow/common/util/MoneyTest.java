package com.ledgerflow.common.util;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.ledgerflow.common.exception.BusinessException;
import java.math.BigDecimal;
import org.junit.jupiter.api.Test;

class MoneyTest {
    @Test
    void normalizesToTwoDecimalsWithoutRounding() {
        assertEquals(new BigDecimal("10.50"), Money.normalizePositive(new BigDecimal("10.5")));
        assertEquals(new BigDecimal("10.00"), Money.normalizePositive(new BigDecimal("10.000")));
    }

    @Test
    void rejectsMoreThanTwoDecimals() {
        assertThrows(BusinessException.class, () -> Money.normalizePositive(new BigDecimal("0.005")));
    }

    @Test
    void rejectsZeroNegativeNullAndOverflow() {
        assertFalse(Money.isValidPositive(BigDecimal.ZERO));
        assertFalse(Money.isValidPositive(new BigDecimal("-1")));
        assertFalse(Money.isValidPositive(null));
        assertFalse(Money.isValidPositive(new BigDecimal("100000000000000000.00")));
        assertTrue(Money.isValidPositive(Money.MAX));
    }
}
