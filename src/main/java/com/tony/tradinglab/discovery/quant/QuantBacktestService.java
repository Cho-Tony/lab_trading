package com.tony.tradinglab.discovery.quant;

import com.tony.tradinglab.universe.UniverseTarget;
import com.tony.tradinglab.fundamental.domain.FundamentalDataCollectionPolicy;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import static com.tony.tradinglab.discovery.quant.QuantBacktestReport.*;

@Service
@RequiredArgsConstructor
public class QuantBacktestService {

    private final QuantDiscoveryEngine quantDiscoveryEngine;

    private final QuantUniverseProvider quantUniverseProvider;

    private final QuantBacktestSampleFactory
            quantBacktestSampleFactory;


    public List<QuantBacktestSample> run(
            LocalDate observationDate
    ) {
        return execute(observationDate, null, false).samples();
    }

    /**
     * Same calculations as run(), with diagnostics. A null priceRangeEnd leaves maturity unknown.
     * The boundary must describe the dataset, not the last available quote for an individual stock.
     * Universe exclusions and generated-sample horizon denominators are reported separately.
     */
    public QuantBacktestReport runWithCoverage(LocalDate observationDate, LocalDate priceRangeEnd) {
        return execute(observationDate, priceRangeEnd, true);
    }

    public QuantBacktestReport runWithCoverage(List<LocalDate> observationDates, LocalDate priceRangeEnd) {
        List<QuantBacktestSample> samples = new ArrayList<>();
        List<Opportunity> opportunities = new ArrayList<>();
        if (observationDates != null) {
            observationDates.stream().filter(java.util.Objects::nonNull).distinct().sorted().forEach(date -> {
                QuantBacktestReport report = runWithCoverage(date, priceRangeEnd);
                samples.addAll(report.samples());
                opportunities.addAll(report.opportunities());
            });
        }
        return new QuantBacktestReport(priceRangeEnd, samples, opportunities);
    }

    private QuantBacktestReport execute(LocalDate observationDate, LocalDate priceRangeEnd, boolean diagnose) {

        if (observationDate == null) {
            return new QuantBacktestReport(priceRangeEnd, List.of(), List.of());
        }


        /*
         * 해당 시점의 Universe.
         *
         * 장기적으로 Universe 자체도 PIT가 되므로
         * observationDate를 그대로 전달한다.
         */
        List<UniverseTarget> universe =
                quantUniverseProvider
                        .getUniverse(
                                observationDate
                        );


        if (universe.isEmpty()) {
            return new QuantBacktestReport(priceRangeEnd, List.of(), List.of());
        }


        /*
         * Candidate -> exchange 연결용.
         */
        Map<String, UniverseTarget> targetBySymbol =
                universe.stream()

                        .collect(
                                Collectors.toMap(
                                        UniverseTarget::symbol,
                                        Function.identity()
                                )
                        );


        /*
         * observationDate 시점에서
         * 실제로 알 수 있었던 정보만 이용하여
         * Quant Score를 계산한다.
         */
        List<DiscoveryDiagnostic> discoveryDiagnostics = new ArrayList<>();
        List<QuantDiscoveryCandidate> candidates = diagnose
                ? quantDiscoveryEngine.discoverWithDiagnostics(observationDate,
                        FundamentalDataCollectionPolicy.READ_ONLY, discoveryDiagnostics::add)
                : quantDiscoveryEngine.discover(observationDate, FundamentalDataCollectionPolicy.READ_ONLY);


        /*
         * 이후 실제 가격을 결합하여
         * supervised/backtest sample 생성.
         */
        List<QuantBacktestSample> samples = new ArrayList<>();
        Map<String, Opportunity> outcomes = new LinkedHashMap<>();
        for (DiscoveryDiagnostic d : discoveryDiagnostics) {
            boolean scoreAvailable = d.status() == OpportunityStatus.SCORE_AVAILABLE;
            // Preserve success under the original target symbol even if legacy routing skips
            // the normalized candidate. A real sample evaluation below replaces this outcome.
            outcomes.put(d.symbol(), new Opportunity(observationDate, d.stockId(), d.symbol(),
                    d.exchange(), scoreAvailable, null, null,
                    scoreAvailable ? OpportunityStatus.ROUTING_EXCLUDED : d.status(), List.of()));
        }
        for (QuantDiscoveryCandidate candidate : candidates) {
            UniverseTarget target = targetBySymbol.get(candidate.symbol());
            if (target == null) { continue; } // Preserve legacy universe routing and exclusion.
            if (diagnose) {
                SampleEvaluation evaluation = quantBacktestSampleFactory.createWithDiagnostics(
                        candidate, target.exchange(), priceRangeEnd);
                evaluation.sample().ifPresent(samples::add);
                outcomes.put(target.symbol(), new Opportunity(observationDate, candidate.stockId(),
                        target.symbol(), target.exchange(), candidate.score() != null,
                        evaluation.entryPriceAvailable(), evaluation.entryPriceDate(),
                        evaluation.status(), evaluation.horizons()));
            } else {
                quantBacktestSampleFactory.create(candidate, target.exchange()).ifPresent(samples::add);
            }
        }
        List<Opportunity> opportunities = diagnose ? universe.stream().map(target ->
                outcomes.getOrDefault(target.symbol(), new Opportunity(observationDate, null,
                        target.symbol(), target.exchange(), false, null, null,
                        OpportunityStatus.SCORE_NOT_RETURNED_UNKNOWN, List.of()))).toList() : List.of();
        return new QuantBacktestReport(priceRangeEnd, samples, opportunities);
    }

    public List<QuantBacktestSample> run(
            List<LocalDate> observationDates
    ) {

        if (observationDates == null
                || observationDates.isEmpty()) {

            return List.of();
        }


        return observationDates.stream()

                .filter(
                        date ->
                                date != null
                )

                .distinct()

                .sorted()

                .flatMap(
                        date ->
                                run(date)
                                        .stream()
                )

                .toList();
    }
}
