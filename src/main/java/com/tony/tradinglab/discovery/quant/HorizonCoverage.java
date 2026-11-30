package com.tony.tradinglab.discovery.quant;

import java.math.BigDecimal;
import java.math.RoundingMode;

/** Denominator is generated samples in this group, not universe or scoring opportunities. */
public record HorizonCoverage(int targetCount, int validReturnCount, int missingReturnCount,
                              BigDecimal coveragePct) {
    public static HorizonCoverage of(int targetCount, int validReturnCount) {
        if (targetCount < 0 || validReturnCount < 0 || validReturnCount > targetCount) {
            throw new IllegalArgumentException("Invalid coverage counts");
        }
        return new HorizonCoverage(targetCount, validReturnCount, targetCount - validReturnCount,
                targetCount == 0 ? null : BigDecimal.valueOf(validReturnCount)
                        .multiply(BigDecimal.valueOf(100))
                        .divide(BigDecimal.valueOf(targetCount), 2, RoundingMode.HALF_UP));
    }
}
