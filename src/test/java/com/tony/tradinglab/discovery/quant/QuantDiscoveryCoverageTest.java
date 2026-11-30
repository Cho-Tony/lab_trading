package com.tony.tradinglab.discovery.quant;

import com.tony.tradinglab.fundamental.domain.ValuationPeerSnapshotInput;
import com.tony.tradinglab.fundamental.service.PointInTimeValuationComparisonService;
import com.tony.tradinglab.fundamental.service.PointInTimeValuationSnapshotService;
import com.tony.tradinglab.price.domain.StockPrice;
import com.tony.tradinglab.price.service.MarketPriceProvider;
import com.tony.tradinglab.universe.UniverseTarget;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.*;
import static com.tony.tradinglab.discovery.quant.QuantBacktestReport.*;
import static com.tony.tradinglab.fundamental.domain.FundamentalDataCollectionPolicy.READ_ONLY;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class QuantDiscoveryCoverageTest {
    @ParameterizedTest
    @ValueSource(strings = {"abc", " abc ", " ABC "})
    void routingExclusionPreservesSuccessfulDiscoveryIdentityAndScore(String universeSymbol) {
        LocalDate date = LocalDate.of(2021, 3, 31);
        var universe = mock(QuantUniverseProvider.class);
        when(universe.getUniverse(date)).thenReturn(List.of(target(universeSymbol)));
        var snapshots = mock(PointInTimeValuationSnapshotService.class);
        var comparison = mock(PointInTimeValuationComparisonService.class);
        var scorer = mock(QuantScorer.class);
        var snapshot = snapshot(1L, "ABC", date);
        when(snapshots.analyze(universeSymbol, "NASDAQ", date, READ_ONLY))
                .thenReturn(Optional.of(snapshot));
        var score = new QuantScoreBreakdown(BigDecimal.TEN, BigDecimal.TEN, BigDecimal.TEN,
                true, BigDecimal.TEN);
        when(scorer.score(snapshot, null)).thenReturn(score);
        var engine = new DefaultQuantDiscoveryEngine(universe, snapshots, comparison, scorer);
        var prices = mock(MarketPriceProvider.class);
        var service = new QuantBacktestService(engine, universe, new QuantBacktestSampleFactory(prices));

        var report = service.runWithCoverage(date, null);

        assertThat(report.universeCandidateCount()).isEqualTo(1);
        assertThat(report.scoreSuccessCount()).isEqualTo(1);
        assertThat(report.scoreUnavailableCount()).isZero();
        assertThat(report.generatedSampleCount()).isZero();
        assertThat(report.excludedCount()).isEqualTo(1);
        assertThat(report.entryNotAssessedCount()).isEqualTo(1);
        assertThat(report.entryPriceAvailableCount()).isZero();
        assertThat(report.entryPriceMissingCount()).isZero();
        assertThat(report.opportunities()).singleElement().satisfies(opportunity -> {
            assertThat(opportunity.stockId()).isEqualTo(1L);
            assertThat(opportunity.symbol()).isEqualTo(universeSymbol);
            assertThat(opportunity.exchange()).isEqualTo("NASDAQ");
            assertThat(opportunity.observationDate()).isEqualTo(date);
            assertThat(opportunity.scoreAvailable()).isTrue();
            assertThat(opportunity.entryPriceAvailable()).isNull();
            assertThat(opportunity.entryPriceDate()).isNull();
            assertThat(opportunity.status()).isEqualTo(OpportunityStatus.ROUTING_EXCLUDED);
            assertThat(opportunity.horizons()).isEmpty();
        });
        assertThat(report.horizon(3).coverage()).isEqualTo(HorizonCoverage.of(0, 0));
        assertThat(report.samples()).isEmpty();
        assertThat(service.run(date)).isEmpty();
        verifyNoInteractions(prices);
        verify(snapshots, times(2)).analyze(universeSymbol, "NASDAQ", date, READ_ONLY);
        verify(scorer, times(2)).score(snapshot, null);
    }

    @Test
    void reportsDiscoveryFailuresWithoutInventingStockIdsOrFinancialCauses() {
        LocalDate date = LocalDate.of(2021, 3, 31);
        var universe = mock(QuantUniverseProvider.class);
        when(universe.getUniverse(date)).thenReturn(List.of(target("GOOD"), target("EMPTY"),
                target("THREW"), target("BAD_SCORE")));
        var snapshots = mock(PointInTimeValuationSnapshotService.class);
        var comparison = mock(PointInTimeValuationComparisonService.class);
        var scorer = mock(QuantScorer.class);
        var good = snapshot(1L, "GOOD", date);
        var badScore = snapshot(4L, "BAD_SCORE", date);
        when(snapshots.analyze("GOOD", "NASDAQ", date, READ_ONLY)).thenReturn(Optional.of(good));
        when(snapshots.analyze("EMPTY", "NASDAQ", date, READ_ONLY)).thenReturn(Optional.empty());
        when(snapshots.analyze("THREW", "NASDAQ", date, READ_ONLY))
                .thenThrow(new IllegalStateException("unknown failure"));
        when(snapshots.analyze("BAD_SCORE", "NASDAQ", date, READ_ONLY)).thenReturn(Optional.of(badScore));
        var score = new QuantScoreBreakdown(BigDecimal.TEN, BigDecimal.TEN, BigDecimal.TEN, true, BigDecimal.TEN);
        when(scorer.score(good, null)).thenReturn(score);
        when(scorer.score(badScore, null)).thenThrow(new IllegalStateException("score failed"));
        var engine = new DefaultQuantDiscoveryEngine(universe, snapshots, comparison, scorer);
        List<DiscoveryDiagnostic> diagnostics = new ArrayList<>();
        assertThat(engine.discoverWithDiagnostics(date, READ_ONLY, diagnostics::add))
                .isEqualTo(engine.discover(date, READ_ONLY));
        assertThat(diagnostics).extracting(DiscoveryDiagnostic::status).containsExactly(
                OpportunityStatus.SNAPSHOT_UNAVAILABLE, OpportunityStatus.SNAPSHOT_FAILED,
                OpportunityStatus.SCORE_AVAILABLE, OpportunityStatus.SCORING_FAILED);
        assertThat(diagnostics).extracting(DiscoveryDiagnostic::stockId).containsExactly(null, null, 1L, 4L);

        var prices = mock(MarketPriceProvider.class);
        var quote = mock(StockPrice.class);
        when(quote.getTradeDate()).thenReturn(date);
        when(quote.getClose()).thenReturn(BigDecimal.TEN);
        when(prices.getAsOf(1L, date)).thenReturn(Optional.of(quote));
        var service = new QuantBacktestService(engine, universe, new QuantBacktestSampleFactory(prices));
        var report = service.runWithCoverage(date, null);
        assertThat(report.universeCandidateCount()).isEqualTo(4);
        assertThat(report.scoreSuccessCount()).isEqualTo(1);
        assertThat(report.scoreUnavailableCount()).isEqualTo(3);
        assertThat(report.generatedSampleCount()).isEqualTo(1);
        assertThat(report.entryNotAssessedCount()).isEqualTo(3);
        assertThat(report.opportunityCounts()).containsEntry(OpportunityStatus.SNAPSHOT_UNAVAILABLE, 1L)
                .containsEntry(OpportunityStatus.SNAPSHOT_FAILED, 1L)
                .containsEntry(OpportunityStatus.SCORING_FAILED, 1L);
        assertThat(report.horizon(3).statuses()).containsEntry(HorizonStatus.FUTURE_PRICE_MISSING_UNKNOWN, 1L);
        assertThat(report.samples().get(0).score()).isSameAs(score);
        verify(snapshots, times(3)).analyze("GOOD", "NASDAQ", date, READ_ONLY);
        verify(prices, never()).getAsOf(anyString(), anyString(), any());
    }

    private UniverseTarget target(String symbol) {
        return new UniverseTarget(symbol, symbol, "NASDAQ", "US", "USD", "Tech", "Software");
    }
    private ValuationPeerSnapshotInput snapshot(Long id, String symbol, LocalDate date) {
        var snapshot = mock(ValuationPeerSnapshotInput.class);
        when(snapshot.stockId()).thenReturn(id);
        when(snapshot.symbol()).thenReturn(symbol);
        when(snapshot.observationDate()).thenReturn(date);
        return snapshot;
    }
}
