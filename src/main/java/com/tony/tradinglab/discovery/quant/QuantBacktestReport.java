package com.tony.tradinglab.discovery.quant;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;

/**
 * Diagnostic sidecar; no inferred corporate actions and no replacement returns.
 * Opportunities use the unchanged universe routing. Before discovery resolves an identity,
 * symbol/exchange identify the opportunity and stockId is explicitly unknown (null).
 * Horizon denominators contain generated samples only; entry/scoring exclusions are separate.
 */
public record QuantBacktestReport(LocalDate priceRangeEnd, List<QuantBacktestSample> samples,
                                  List<Opportunity> opportunities) {
    public QuantBacktestReport {
        samples = List.copyOf(samples);
        opportunities = List.copyOf(opportunities);
    }

    public int universeCandidateCount() { return opportunities.size(); }
    public long scoreSuccessCount() { return opportunities.stream().filter(Opportunity::scoreAvailable).count(); }
    public long scoreUnavailableCount() { return universeCandidateCount() - scoreSuccessCount(); }
    public int generatedSampleCount() { return samples.size(); }
    public long excludedCount() { return universeCandidateCount() - generatedSampleCount(); }
    public long entryPriceAvailableCount() {
        return opportunities.stream().filter(o -> Boolean.TRUE.equals(o.entryPriceAvailable())).count();
    }
    public long entryPriceMissingCount() {
        return opportunities.stream().filter(o -> Boolean.FALSE.equals(o.entryPriceAvailable())).count();
    }
    public long entryNotAssessedCount() {
        return opportunities.stream().filter(o -> o.entryPriceAvailable() == null).count();
    }
    public Map<OpportunityStatus, Long> opportunityCounts() {
        return opportunities.stream().collect(Collectors.groupingBy(Opportunity::status, Collectors.counting()));
    }
    public HorizonSummary horizon(int months) {
        if (months != 3 && months != 6 && months != 12) {
            throw new IllegalArgumentException("Only 3/6/12 month horizons are supported");
        }
        List<HorizonDiagnostic> values = opportunities.stream().flatMap(o -> o.horizons().stream())
                .filter(h -> h.months() == months).toList();
        int valid = (int) values.stream().filter(h -> h.status() == HorizonStatus.AVAILABLE).count();
        Map<HorizonStatus, Long> reasons = values.stream()
                .collect(Collectors.groupingBy(HorizonDiagnostic::status, Collectors.counting()));
        return new HorizonSummary(months, HorizonCoverage.of(values.size(), valid), Map.copyOf(reasons));
    }

    public enum OpportunityStatus {
        SCORE_AVAILABLE, SNAPSHOT_UNAVAILABLE, SNAPSHOT_FAILED, SCORING_FAILED,
        SCORE_NOT_RETURNED_UNKNOWN, INVALID_CANDIDATE,
        ENTRY_PRICE_MISSING, ENTRY_CLOSE_INVALID, SAMPLE_CREATED,
        /** Discovery succeeded, but existing symbol routing did not evaluate a sample. */
        ROUTING_EXCLUDED
    }
    public enum HorizonStatus { AVAILABLE, FUTURE_PRICE_MISSING_UNKNOWN, INVALID_CLOSE, IMMATURE }

    /** stockId stays null when discovery failed before identity was available. */
    public record DiscoveryDiagnostic(LocalDate observationDate, String symbol, String exchange,
                                      Long stockId, OpportunityStatus status) { }
    public record HorizonDiagnostic(int months, LocalDate targetDate, LocalDate actualPriceDate,
                                    String priceSource, HorizonStatus status) { }
    public record HorizonSummary(int months, HorizonCoverage coverage, Map<HorizonStatus, Long> statuses) { }
    /** entryPriceAvailable=null means not assessed; true includes an observed invalid close. */
    public record Opportunity(LocalDate observationDate, Long stockId, String symbol, String exchange,
                              boolean scoreAvailable, Boolean entryPriceAvailable, LocalDate entryPriceDate,
                              OpportunityStatus status, List<HorizonDiagnostic> horizons) {
        public Opportunity { horizons = List.copyOf(horizons); }
    }
    public record SampleEvaluation(Optional<QuantBacktestSample> sample, Boolean entryPriceAvailable,
                                   LocalDate entryPriceDate, OpportunityStatus status,
                                   List<HorizonDiagnostic> horizons) {
        public SampleEvaluation { horizons = List.copyOf(horizons); }
    }
}
