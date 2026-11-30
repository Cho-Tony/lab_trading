package com.tony.tradinglab.discovery.quant;

import com.tony.tradinglab.fundamental.domain.FundamentalDataCollectionPolicy;
import java.time.LocalDate;
import java.util.List;
import java.util.function.Consumer;

public interface QuantDiscoveryEngine {

    default List<QuantDiscoveryCandidate> discover(
            LocalDate observationDate
    ) {
        return discover(observationDate, FundamentalDataCollectionPolicy.AUTO_SYNC_IF_EMPTY);
    }

    List<QuantDiscoveryCandidate> discover(
            LocalDate observationDate,
            FundamentalDataCollectionPolicy collectionPolicy
    );

    /** Optional diagnostics; legacy engines can leave unresolved opportunities to the caller. */
    default List<QuantDiscoveryCandidate> discoverWithDiagnostics(
            LocalDate date, FundamentalDataCollectionPolicy policy,
            Consumer<QuantBacktestReport.DiscoveryDiagnostic> diagnostics) {
        return discover(date, policy);
    }
}
