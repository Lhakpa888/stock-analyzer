package com.lhakpa.stock_analyzer11102026.analysis.health;

import java.time.LocalDate;
import java.util.List;

/**
 * Financial Health assessment, deliberately separate from CAN SLIM and technical scores.
 *
 * @param score           0–100 over applicable components with data; null when rating is INSUFFICIENT_DATA
 * @param completenessPct share of applicable component weight that had data
 */
public record FinancialHealthResult(Double score, Rating rating, double completenessPct,
                                    BalanceSheetType balanceSheetType, List<HealthComponent> components,
                                    List<HealthMetric> metrics, Valuation valuation, List<String> notes,
                                    String methodologyVersion) {

    public enum Rating { STRONG, ADEQUATE, WEAK, INSUFFICIENT_DATA }

    /** UNCLASSIFIED (no current assets/liabilities reported) is typical of banks, insurers and other financials. */
    public enum BalanceSheetType { CLASSIFIED, UNCLASSIFIED }

    public enum ComponentStatus { PASS, PARTIAL, FAIL, NOT_APPLICABLE, INSUFFICIENT_DATA }

    public record HealthComponent(String key, String name, double points, double maxPoints, ComponentStatus status,
                                  List<String> evidence) { }

    /** One computed ratio with the reporting period and the date it became public. */
    public record HealthMetric(String key, double value, String unit, LocalDate periodEnd, LocalDate filed) { }

    /** Informational only; valuation never contributes to the health score. */
    public record Valuation(Double marketCap, Double priceToEarnings, Double priceToSales, Double priceToBook,
                            List<String> unavailable) { }

    public HealthMetric metric(String key) {
        return metrics.stream().filter(m -> m.key().equals(key)).findFirst().orElse(null);
    }

    public FinancialHealthResult {
        components = List.copyOf(components);
        metrics = List.copyOf(metrics);
        notes = List.copyOf(notes);
    }
}
