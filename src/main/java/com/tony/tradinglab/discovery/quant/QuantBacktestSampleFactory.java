package com.tony.tradinglab.discovery.quant;

import com.tony.tradinglab.price.service.MarketPriceProvider;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.Optional;
import java.util.ArrayList;
import java.util.List;
import static com.tony.tradinglab.discovery.quant.QuantBacktestReport.*;

@Component
@RequiredArgsConstructor
public class QuantBacktestSampleFactory {

    private static final BigDecimal HUNDRED =
            BigDecimal.valueOf(100);


    private final MarketPriceProvider marketPriceProvider;


    public Optional<QuantBacktestSample> create(
            QuantDiscoveryCandidate candidate,
            String exchange
    ) {
        return createWithDiagnostics(candidate, exchange, null).sample();
    }

    /** priceRangeEnd is explicit dataset metadata, never the wall clock or a per-stock last quote. */
    public SampleEvaluation createWithDiagnostics(QuantDiscoveryCandidate candidate, String exchange,
                                                   LocalDate priceRangeEnd) {
        List<HorizonDiagnostic> diagnostics = new ArrayList<>();

        if (candidate == null
                || candidate.stockId() == null
                || candidate.symbol() == null
                || candidate.symbol().isBlank()
                || candidate.observationDate() == null
                || candidate.score() == null
                || exchange == null
                || exchange.isBlank()) {

            return new SampleEvaluation(Optional.empty(), null, null,
                    OpportunityStatus.INVALID_CANDIDATE, List.of());
        }


        Long stockId = candidate.stockId();


        /*
         * Entry Price
         *
         * 기준일 당일이 휴장일일 수도 있으므로
         * observationDate 이하의 가장 최근 가격을 사용한다.
         */
        var entryPriceOptional =
                marketPriceProvider
                        .getAsOf(
                                stockId,
                                candidate.observationDate()
                        );


        if (entryPriceOptional.isEmpty()) {
            return new SampleEvaluation(Optional.empty(), false, null,
                    OpportunityStatus.ENTRY_PRICE_MISSING, List.of());
        }


        var entryPriceEntity =
                entryPriceOptional.get();


        BigDecimal entryPrice =
                entryPriceEntity.getClose();


        if (entryPrice == null
                || entryPrice.signum() <= 0) {

            return new SampleEvaluation(Optional.empty(), true, entryPriceEntity.getTradeDate(),
                    OpportunityStatus.ENTRY_CLOSE_INVALID, List.of());
        }


        /*
         * Future horizons
         */
        HorizonResult threeMonth =
                resolveHorizon(
                        stockId,
                        candidate.observationDate()
                                .plusMonths(3),
                        entryPrice, 3, priceRangeEnd, diagnostics
                );


        HorizonResult sixMonth =
                resolveHorizon(
                        stockId,
                        candidate.observationDate()
                                .plusMonths(6),
                        entryPrice, 6, priceRangeEnd, diagnostics
                );


        HorizonResult twelveMonth =
                resolveHorizon(
                        stockId,
                        candidate.observationDate()
                                .plusMonths(12),
                        entryPrice, 12, priceRangeEnd, diagnostics
                );


        /*
         * 미래 데이터가 아직 없는 horizon은
         * null로 남긴다.
         *
         * 예:
         * 3M 데이터 있음
         * 6M 데이터 있음
         * 12M 데이터 없음
         *
         * 이런 경우도 sample 자체는 보존한다.
         */
        Optional<QuantBacktestSample> sample = Optional.of(
                new QuantBacktestSample(

                        candidate.stockId(),

                        candidate.symbol(),

                        candidate.observationDate(),

                        entryPriceEntity.getTradeDate(),

                        entryPrice,

                        candidate.score(),

                        threeMonth.priceDate(),
                        threeMonth.price(),
                        threeMonth.returnPct(),

                        sixMonth.priceDate(),
                        sixMonth.price(),
                        sixMonth.returnPct(),

                        twelveMonth.priceDate(),
                        twelveMonth.price(),
                        twelveMonth.returnPct()
                )
        );
        return new SampleEvaluation(sample, true, entryPriceEntity.getTradeDate(),
                OpportunityStatus.SAMPLE_CREATED, diagnostics);
    }


    private HorizonResult resolveHorizon(
            Long stockId,
            LocalDate targetDate,
            BigDecimal entryPrice, int months, LocalDate priceRangeEnd,
            List<HorizonDiagnostic> diagnostics
    ) {

        var priceOptional =
                marketPriceProvider
                        .getAsOf(
                                stockId,
                                targetDate
                        );


        if (priceOptional.isEmpty()) {

            diagnostics.add(new HorizonDiagnostic(months, targetDate, null, "stock_prices.close",
                    priceRangeEnd != null && targetDate.isAfter(priceRangeEnd)
                            ? HorizonStatus.IMMATURE : HorizonStatus.FUTURE_PRICE_MISSING_UNKNOWN));
            return HorizonResult.empty();
        }


        var priceEntity =
                priceOptional.get();


        BigDecimal price =
                priceEntity.getClose();


        if (price == null
                || price.signum() <= 0) {

            diagnostics.add(new HorizonDiagnostic(months, targetDate, priceEntity.getTradeDate(),
                    "stock_prices.close", HorizonStatus.INVALID_CLOSE));
            return HorizonResult.empty();
        }


        BigDecimal returnPct =
                calculateReturnPct(
                        entryPrice,
                        price
                );


        diagnostics.add(new HorizonDiagnostic(months, targetDate, priceEntity.getTradeDate(),
                "stock_prices.close", HorizonStatus.AVAILABLE));
        return new HorizonResult(
                priceEntity.getTradeDate(),
                price,
                returnPct
        );
    }


    private BigDecimal calculateReturnPct(
            BigDecimal entryPrice,
            BigDecimal exitPrice
    ) {

        if (entryPrice == null
                || exitPrice == null
                || entryPrice.signum() <= 0) {

            return null;
        }


        return exitPrice
                .subtract(
                        entryPrice
                )
                .divide(
                        entryPrice,
                        8,
                        RoundingMode.HALF_UP
                )
                .multiply(
                        HUNDRED
                )
                .setScale(
                        2,
                        RoundingMode.HALF_UP
                );
    }


    private record HorizonResult(
            LocalDate priceDate,
            BigDecimal price,
            BigDecimal returnPct
    ) {

        private static HorizonResult empty() {

            return new HorizonResult(
                    null,
                    null,
                    null
            );
        }
    }
}
