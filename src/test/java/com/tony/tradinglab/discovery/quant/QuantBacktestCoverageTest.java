package com.tony.tradinglab.discovery.quant;

import com.tony.tradinglab.price.domain.StockPrice;
import com.tony.tradinglab.price.repository.StockPriceRepository;
import com.tony.tradinglab.price.service.MarketPriceProvider;
import com.tony.tradinglab.stock.domain.Stock;
import com.tony.tradinglab.stock.repository.StockRepository;
import com.tony.tradinglab.universe.UniverseTarget;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.*;
import static com.tony.tradinglab.discovery.quant.QuantBacktestReport.*;
import static com.tony.tradinglab.fundamental.domain.FundamentalDataCollectionPolicy.READ_ONLY;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;

class QuantBacktestCoverageTest {
    private static final LocalDate DATE = LocalDate.of(2021, 8, 31);
    private static final QuantScoreBreakdown SCORE = new QuantScoreBreakdown(
            BigDecimal.TEN, BigDecimal.TEN, BigDecimal.TEN, true, BigDecimal.TEN);
    private final List<StockPrice> data = new ArrayList<>();
    private final StockRepository stocks = mock(StockRepository.class);
    private final StockPriceRepository prices = mock(StockPriceRepository.class);
    private QuantBacktestSampleFactory factory;

    @BeforeEach
    void setUp() {
        when(prices.findTopByStockIdAndTradeDateLessThanEqualOrderByTradeDateDesc(anyLong(), any()))
                .thenAnswer(call -> {
                    Long id = call.getArgument(0);
                    LocalDate date = call.getArgument(1);
                    return data.stream().filter(p -> id.equals(p.getStock().getId()))
                            .filter(p -> !p.getTradeDate().isAfter(date))
                            .max(Comparator.comparing(StockPrice::getTradeDate));
                });
        factory = new QuantBacktestSampleFactory(new MarketPriceProvider(stocks, prices));
    }

    @Test
    void reportsMissingEntryWithoutCreatingSampleOrLookingUpFuturePrices() {
        var result = factory.createWithDiagnostics(candidate(1), "NASDAQ", DATE.plusYears(1));
        assertThat(result.sample()).isEmpty();
        assertThat(result.entryPriceAvailable()).isFalse();
        assertThat(result.status()).isEqualTo(OpportunityStatus.ENTRY_PRICE_MISSING);
        assertThat(result.horizons()).isEmpty();
        verify(prices).findTopByStockIdAndTradeDateLessThanEqualOrderByTradeDateDesc(1L, DATE);
        verifyNoMoreInteractions(prices);
        verifyNoInteractions(stocks);
    }

    @Test
    void onlyThreeMonthsAvailableAndImmaturityRequiresExplicitBoundary() {
        price(1, DATE, "3");
        price(1, DATE.plusMonths(3), "4");
        var known = factory.createWithDiagnostics(candidate(1), "NASDAQ", DATE.plusMonths(6));
        var unknown = factory.createWithDiagnostics(candidate(1), "NASDAQ", null);
        assertThat(known.sample()).isEqualTo(factory.create(candidate(1), "NASDAQ"));
        assertThat(unknown.sample()).isEqualTo(known.sample());
        assertThat(known.sample().orElseThrow().threeMonthReturnPct()).isEqualTo(new BigDecimal("33.33"));
        assertThat(known.horizons()).extracting(HorizonDiagnostic::status).containsExactly(
                HorizonStatus.AVAILABLE, HorizonStatus.FUTURE_PRICE_MISSING_UNKNOWN, HorizonStatus.IMMATURE);
        assertThat(unknown.horizons()).extracting(HorizonDiagnostic::status).containsExactly(
                HorizonStatus.AVAILABLE, HorizonStatus.FUTURE_PRICE_MISSING_UNKNOWN,
                HorizonStatus.FUTURE_PRICE_MISSING_UNKNOWN);
        assertThat(known.horizons().get(1).targetDate()).isEqualTo(LocalDate.of(2022, 2, 28));
        assertThat(known.horizons().get(0).actualPriceDate()).isEqualTo(DATE.plusMonths(3));
        assertThat(known.horizons().get(0).priceSource()).isEqualTo("stock_prices.close");
        verifyNoInteractions(stocks);
    }

    @Test
    void allMissingDoesNotInferDelistingOrBorrowReusedTickerPrices() {
        price(1, DATE, "100");
        for (int months : new int[]{3, 6, 12}) { price(2, DATE.plusMonths(months), "900"); }
        var report = factory.createWithDiagnostics(candidate(1), "NASDAQ", null);
        assertThat(report.sample()).isPresent();
        assertThat(report.horizons()).allSatisfy(h ->
                assertThat(h.status()).isEqualTo(HorizonStatus.FUTURE_PRICE_MISSING_UNKNOWN));
        assertThat(report.sample().orElseThrow().twelveMonthReturnPct()).isNull();
        verify(prices, never()).findTopByStockIdAndTradeDateLessThanEqualOrderByTradeDateDesc(eq(2L), any());
        verifyNoInteractions(stocks);
    }

    @Test
    void preservesSevenDayBoundaryAndObservedInvalidClose() {
        price(1, DATE.minusDays(7), "100");
        price(1, DATE.plusMonths(3).minusDays(7), "110");
        price(1, DATE.plusMonths(6).minusDays(8), "120");
        price(1, DATE.plusMonths(12), "0");
        var evaluation = factory.createWithDiagnostics(candidate(1), "NASDAQ", null);
        assertThat(evaluation.entryPriceDate()).isEqualTo(DATE.minusDays(7));
        assertThat(evaluation.sample().orElseThrow().threeMonthReturnPct()).isEqualTo(new BigDecimal("10.00"));
        assertThat(evaluation.horizons()).extracting(HorizonDiagnostic::status).containsExactly(
                HorizonStatus.AVAILABLE, HorizonStatus.FUTURE_PRICE_MISSING_UNKNOWN, HorizonStatus.INVALID_CLOSE);
        assertThat(evaluation.horizons().get(2).actualPriceDate()).isEqualTo(DATE.plusMonths(12));
    }

    @Test
    void invalidEntryIsObservedButRejectedAndNoHorizonIsInvented() {
        price(1, DATE, "0");
        var evaluation = factory.createWithDiagnostics(candidate(1), "NASDAQ", null);
        assertThat(evaluation.sample()).isEmpty();
        assertThat(evaluation.entryPriceAvailable()).isTrue();
        assertThat(evaluation.status()).isEqualTo(OpportunityStatus.ENTRY_CLOSE_INVALID);
        assertThat(evaluation.horizons()).isEmpty();
        assertThat(factory.createWithDiagnostics(candidate(null), "NASDAQ", null).status())
                .isEqualTo(OpportunityStatus.INVALID_CANDIDATE);
    }

    @Test
    void serviceSeparatesUniverseScoringEntryAndHorizonDenominatorsWithoutChangingLegacyRun() {
        var universe = mock(QuantUniverseProvider.class);
        var engine = mock(QuantDiscoveryEngine.class);
        var targets = List.of(target("ABC"), target("NOENTRY"), target("NOSCORE"));
        when(universe.getUniverse(DATE)).thenReturn(targets);
        var candidates = List.of(candidate(1), new QuantDiscoveryCandidate(2L, "NOENTRY", DATE, SCORE));
        when(engine.discover(DATE, READ_ONLY)).thenReturn(candidates);
        when(engine.discoverWithDiagnostics(eq(DATE), eq(READ_ONLY), any())).thenReturn(candidates);
        price(1, DATE, "100");
        price(1, DATE.plusMonths(3), "110");
        var service = new QuantBacktestService(engine, universe, factory);
        var report = service.runWithCoverage(DATE, DATE.plusMonths(6));
        assertThat(report.samples()).isEqualTo(service.run(DATE));
        assertThat(report.universeCandidateCount()).isEqualTo(3);
        assertThat(report.scoreSuccessCount()).isEqualTo(2);
        assertThat(report.scoreUnavailableCount()).isEqualTo(1);
        assertThat(report.generatedSampleCount()).isEqualTo(1);
        assertThat(report.excludedCount()).isEqualTo(2);
        assertThat(report.entryPriceAvailableCount()).isEqualTo(1);
        assertThat(report.entryPriceMissingCount()).isEqualTo(1);
        assertThat(report.entryNotAssessedCount()).isEqualTo(1);
        assertThat(report.horizon(3).coverage()).isEqualTo(HorizonCoverage.of(1, 1));
        assertThat(report.horizon(6).coverage()).isEqualTo(HorizonCoverage.of(1, 0));
        assertThat(report.horizon(12).statuses()).containsEntry(HorizonStatus.IMMATURE, 1L);
        assertThat(report.opportunities().get(2).stockId()).isNull();
        assertThat(report.opportunities().get(2).status()).isEqualTo(OpportunityStatus.SCORE_NOT_RETURNED_UNKNOWN);
        verifyNoInteractions(stocks);
    }

    @Test
    void multipleDatesAreDistinctSortedAndReadOnly() {
        var universe = mock(QuantUniverseProvider.class);
        when(universe.getUniverse(any())).thenReturn(List.of(target("ABC")));
        List<LocalDate> called = new ArrayList<>();
        QuantDiscoveryEngine engine = (date, policy) -> {
            assertThat(policy).isEqualTo(READ_ONLY);
            called.add(date);
            return List.of();
        };
        var service = new QuantBacktestService(engine, universe, factory);
        var report = service.runWithCoverage(Arrays.asList(DATE.plusMonths(3), DATE, DATE, null), null);
        assertThat(called).containsExactly(DATE, DATE.plusMonths(3));
        assertThat(report.universeCandidateCount()).isEqualTo(2);
        assertThat(report.horizon(3).coverage()).isEqualTo(HorizonCoverage.of(0, 0));
        assertThat(service.runWithCoverage((LocalDate) null, null).opportunities()).isEmpty();
        verifyNoInteractions(prices, stocks);
    }

    private QuantDiscoveryCandidate candidate(Integer id) {
        return new QuantDiscoveryCandidate(id == null ? null : id.longValue(), "ABC", DATE, SCORE);
    }
    private UniverseTarget target(String symbol) {
        return new UniverseTarget(symbol, symbol, "NASDAQ", "US", "USD", "Tech", "Software");
    }
    private void price(long id, LocalDate date, String close) {
        Stock stock = new Stock("ABC", "Security " + id, "NASDAQ", "US", "USD");
        ReflectionTestUtils.setField(stock, "id", id);
        BigDecimal value = new BigDecimal(close);
        data.add(new StockPrice(stock, date, value, value, value, value, BigDecimal.ONE, 1L));
    }
}
