package com.lhakpa.stock_analyzer11102026.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.util.List;

/** Daily-bar history ingestion. Benchmarks ({@code app.data.benchmarks}) are always included. */
@ConfigurationProperties(prefix = "app.ingestion")
public class IngestionProperties {

    private boolean enabled = false;
    private String cron = "0 15 17 * * MON-FRI";
    private String timezone = "America/New_York";
    private int lookbackYears = 3;
    private int overlapDays = 10;
    private List<String> symbols = List.of();
    /** Top-N Alpaca common stocks by session dollar volume, all prices (0 = off). A liquidity proxy, not an index. */
    private int universeSize = 0;

    public boolean isEnabled() { return enabled; }
    public void setEnabled(boolean enabled) { this.enabled = enabled; }
    public String getCron() { return cron; }
    public void setCron(String cron) { this.cron = cron; }
    public String getTimezone() { return timezone; }
    public void setTimezone(String timezone) { this.timezone = timezone; }
    public int getLookbackYears() { return lookbackYears; }
    public void setLookbackYears(int lookbackYears) { this.lookbackYears = lookbackYears; }
    public int getOverlapDays() { return overlapDays; }
    public void setOverlapDays(int overlapDays) { this.overlapDays = overlapDays; }
    public List<String> getSymbols() { return symbols; }
    public void setSymbols(List<String> symbols) { this.symbols = symbols; }
    public int getUniverseSize() { return universeSize; }
    public void setUniverseSize(int universeSize) { this.universeSize = universeSize; }
}
