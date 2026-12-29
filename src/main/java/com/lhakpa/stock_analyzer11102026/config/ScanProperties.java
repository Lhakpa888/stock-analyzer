package com.lhakpa.stock_analyzer11102026.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.util.List;

/** Daily opportunity-scan configuration. */
@ConfigurationProperties(prefix = "app.scan")
public class ScanProperties {

    private boolean enabled = true;
    private String cron = "0 30 16 * * MON-FRI";
    private String timezone = "America/New_York";
    private int universeMax = 250;
    private String universe = "ALPACA_LIQUID"; // ALPACA_LIQUID | SP500 | NASDAQ100 | NASDAQ_ALL | NASDAQ_ETFS | ETFS | ALL
    private int topN = 10;

    // Eligibility filters applied before opportunity classification.
    private boolean priceFilterEnabled = false; // true → apply minPrice..maxPrice
    private Double minPrice = 20.0;  // null → no lower bound
    private Double maxPrice = 50.0;  // null → no upper bound
    private double minAvgDollarVolume50 = 5_000_000.0;
    private Double minCanSlim;      // null → scoring watchlist threshold
    private double minTechnical = 0.0;
    private List<String> allowedRegimes = List.of(); // empty → all regimes eligible

    public boolean isEnabled() { return enabled; }
    public void setEnabled(boolean enabled) { this.enabled = enabled; }
    public String getCron() { return cron; }
    public void setCron(String cron) { this.cron = cron; }
    public String getTimezone() { return timezone; }
    public void setTimezone(String timezone) { this.timezone = timezone; }
    public int getUniverseMax() { return universeMax; }
    public void setUniverseMax(int universeMax) { this.universeMax = universeMax; }
    public String getUniverse() { return universe; }
    public void setUniverse(String universe) { this.universe = universe; }
    public int getTopN() { return topN; }
    public void setTopN(int topN) { this.topN = topN; }
    public Double getMinPrice() { return minPrice; }
    public void setMinPrice(Double minPrice) { this.minPrice = minPrice; }
    public Double getMaxPrice() { return maxPrice; }
    public void setMaxPrice(Double maxPrice) { this.maxPrice = maxPrice; }

    public boolean isPriceFilterEnabled() { return priceFilterEnabled; }
    public void setPriceFilterEnabled(boolean v) { this.priceFilterEnabled = v; }

    public Double effectiveMinPrice() { return priceFilterEnabled ? minPrice : null; }
    public Double effectiveMaxPrice() { return priceFilterEnabled ? maxPrice : null; }

    public boolean priceInRange(double price) {
        Double lo = effectiveMinPrice(), hi = effectiveMaxPrice();
        return (lo == null || price >= lo) && (hi == null || price <= hi);
    }

    public double getMinAvgDollarVolume50() { return minAvgDollarVolume50; }
    public void setMinAvgDollarVolume50(double v) { this.minAvgDollarVolume50 = v; }
    public Double getMinCanSlim() { return minCanSlim; }
    public void setMinCanSlim(Double minCanSlim) { this.minCanSlim = minCanSlim; }
    public double getMinTechnical() { return minTechnical; }
    public void setMinTechnical(double minTechnical) { this.minTechnical = minTechnical; }
    public List<String> getAllowedRegimes() { return allowedRegimes; }
    public void setAllowedRegimes(List<String> allowedRegimes) { this.allowedRegimes = allowedRegimes; }
}
