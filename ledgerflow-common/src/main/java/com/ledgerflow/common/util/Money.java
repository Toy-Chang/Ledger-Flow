package com.ledgerflow.common.util;

import com.ledgerflow.common.api.ErrorCode;
import com.ledgerflow.common.exception.BusinessException;
import java.math.BigDecimal;

/**
 * Amount rules for all ledger operations: positive, at most 2 decimal places, fits DECIMAL(19,2).
 * Never rounds: an amount that would need rounding is rejected.
 */
public final class Money {
    public static final int SCALE = 2;
    public static final BigDecimal MAX = new BigDecimal("99999999999999999.99");

    private Money() {
    }

    public static BigDecimal normalizePositive(BigDecimal amount) {
        if (amount == null) {
            throw new BusinessException(ErrorCode.INVALID_PARAMETER, "amount is required");
        }
        if (amount.signum() <= 0) {
            throw new BusinessException(ErrorCode.INVALID_PARAMETER, "amount must be greater than 0");
        }
        if (amount.stripTrailingZeros().scale() > SCALE) {
            throw new BusinessException(ErrorCode.INVALID_PARAMETER, "amount must have at most 2 decimal places");
        }
        if (amount.compareTo(MAX) > 0) {
            throw new BusinessException(ErrorCode.INVALID_PARAMETER, "amount exceeds the maximum");
        }
        return amount.setScale(SCALE);
    }

    public static boolean isValidPositive(BigDecimal amount) {
        try {
            normalizePositive(amount);
            return true;
        } catch (BusinessException ex) {
            return false;
        }
    }
}
