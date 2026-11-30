package com.tony.tradinglab.discovery.quant;

import org.junit.jupiter.api.Test;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import static org.assertj.core.api.Assertions.*;

class QuantCoverageAnalyzerTest {
    @Test
    void fourSamplesReportFourThreeTwoWithoutChangingStatistics() {
        List<QuantBacktestSample> samples = List.of(sample(10, "10", "20", "30"),
                sample(11, "20", "40", "50"), sample(12, "30", "60", null),
                sample(13, "40", null, null));
        QuantBacktestAnalyzer analyzer = new QuantBacktestAnalyzer();
        var covered = analyzer.analyzeWithCoverage(samples).get(0);
        assertThat(covered.statistics()).isEqualTo(analyzer.analyzeByTotalScore(samples).get(0));
        assertThat(covered.statistics().sampleCount()).isEqualTo(4);
        assertThat(covered.threeMonth()).isEqualTo(HorizonCoverage.of(4, 4));
        assertThat(covered.sixMonth()).isEqualTo(HorizonCoverage.of(4, 3));
        assertThat(covered.twelveMonth()).isEqualTo(HorizonCoverage.of(4, 2));
        assertThat(covered.sixMonth().coveragePct()).isEqualTo(new BigDecimal("75.00"));
        assertThat(covered.twelveMonth().missingReturnCount()).isEqualTo(2);
        var stats = covered.statistics();
        assertThat(stats.averageThreeMonthReturnPct()).isEqualTo(new BigDecimal("25.00"));
        assertThat(stats.medianThreeMonthReturnPct()).isEqualTo(new BigDecimal("25.00"));
        assertThat(stats.averageSixMonthReturnPct()).isEqualTo(new BigDecimal("40.00"));
        assertThat(stats.medianSixMonthReturnPct()).isEqualTo(new BigDecimal("40.00"));
        assertThat(stats.averageTwelveMonthReturnPct()).isEqualTo(new BigDecimal("40.00"));
        assertThat(stats.medianTwelveMonthReturnPct()).isEqualTo(new BigDecimal("40.00"));
    }

    @Test
    void quintilesKeepMembershipForEveryScoreTypeDespiteMissingReturns() {
        List<QuantBacktestSample> samples = new ArrayList<>();
        for (int i = 0; i < 10; i++) {
            samples.add(sample(i + 1, "10", i % 2 == 0 ? "20" : null, i < 2 ? "30" : null));
        }
        var analyzer = new QuantScoreQuintileAnalyzer();
        for (var scoreType : QuantScoreQuintileAnalyzer.ScoreType.values()) {
            var reports = analyzer.analyzeWithCoverage(samples, scoreType);
            assertThat(reports).extracting(QuantScoreQuintileAnalyzer.CoveredQuintileStats::statistics)
                    .containsExactlyElementsOf(analyzer.analyze(samples, scoreType));
            assertThat(reports).hasSize(5);
            for (int i = 0; i < 5; i++) {
                var report = reports.get(i);
                assertThat(report.statistics().sampleCount()).isEqualTo(2);
                assertThat(report.statistics().minScore()).isEqualByComparingTo(Integer.toString(i * 2 + 1));
                assertThat(report.statistics().maxScore()).isEqualByComparingTo(Integer.toString(i * 2 + 2));
                assertThat(report.threeMonth()).isEqualTo(HorizonCoverage.of(2, 2));
                assertThat(report.sixMonth()).isEqualTo(HorizonCoverage.of(2, 1));
                assertThat(report.twelveMonth()).isEqualTo(HorizonCoverage.of(2, i == 0 ? 2 : 0));
                assertThat(report.statistics().averageSixMonthReturnPct()).isEqualTo(new BigDecimal("20.00"));
                if (i != 0) {
                    assertThat(report.statistics().averageTwelveMonthReturnPct()).isNull();
                    assertThat(report.statistics().medianTwelveMonthReturnPct()).isNull();
                }
            }
        }
    }

    @Test
    void allMissingAndZeroDenominatorsRemainUndefinedRatherThanZeroReturns() {
        var report = new QuantBacktestAnalyzer().analyzeWithCoverage(List.of(sample(100, null, null, null))).get(0);
        assertThat(report.statistics().averageThreeMonthReturnPct()).isNull();
        assertThat(report.statistics().medianThreeMonthReturnPct()).isNull();
        assertThat(report.threeMonth()).isEqualTo(HorizonCoverage.of(1, 0));
        assertThat(HorizonCoverage.of(0, 0).coveragePct()).isNull();
        assertThat(new QuantBacktestAnalyzer().analyzeWithCoverage(null)).isEmpty();
        assertThat(new QuantScoreQuintileAnalyzer().analyzeWithCoverage(List.of(sample(1, null, null, null)),
                QuantScoreQuintileAnalyzer.ScoreType.TOTAL)).isEmpty();
        assertThatThrownBy(() -> HorizonCoverage.of(1, 2)).isInstanceOf(IllegalArgumentException.class);
    }

    private QuantBacktestSample sample(int score, String three, String six, String twelve) {
        BigDecimal value = BigDecimal.valueOf(score);
        return new QuantBacktestSample((long) score, "S" + score, LocalDate.of(2021, 8, 31),
                LocalDate.of(2021, 8, 31), BigDecimal.TEN,
                new QuantScoreBreakdown(value, value, value, true, value),
                null, null, decimal(three), null, null, decimal(six), null, null, decimal(twelve));
    }
    private BigDecimal decimal(String value) { return value == null ? null : new BigDecimal(value); }
}
