package com.lhakpa.stock_analyzer11102026.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.util.List;

/** Data-provider configuration. Credentials come from environment variables, never source code. */
@ConfigurationProperties(prefix = "app.data")
public class DataProperties {

    public enum Mode { DEMO, LIVE }

    private Mode mode = Mode.DEMO;
    private List<String> benchmarks = List.of("SPY", "QQQ");
    private Alpaca alpaca = new Alpaca();
    private Sec sec = new Sec();
    private Http http = new Http();

    public static class Alpaca {
        private String baseUrl = "https://data.alpaca.markets";
        private String tradingBaseUrl = "https://paper-api.alpaca.markets";
        private String keyId = "";
        private String secret = "";
        private String feed = "iex";

        public String getBaseUrl() { return baseUrl; }
        public void setBaseUrl(String v) { this.baseUrl = v; }
        public String getTradingBaseUrl() { return tradingBaseUrl; }
        public void setTradingBaseUrl(String v) { this.tradingBaseUrl = v; }
        public String getKeyId() { return keyId; }
        public void setKeyId(String v) { this.keyId = v; }
        public String getSecret() { return secret; }
        public void setSecret(String v) { this.secret = v; }
        public String getFeed() { return feed; }
        public void setFeed(String v) { this.feed = v; }
    }

    public static class Sec {
        private String userAgent = "";
        private String tickersUrl = "https://www.sec.gov/files/company_tickers.json";
        private String companyFactsUrl = "https://data.sec.gov/api/xbrl/companyfacts";

        public String getUserAgent() { return userAgent; }
        public void setUserAgent(String v) { this.userAgent = v; }
        public String getTickersUrl() { return tickersUrl; }
        public void setTickersUrl(String v) { this.tickersUrl = v; }
        public String getCompanyFactsUrl() { return companyFactsUrl; }
        public void setCompanyFactsUrl(String v) { this.companyFactsUrl = v; }
    }

    public static class Http {
        private int maxAttempts = 3;
        private long backoffMillis = 500;
        private long secMinIntervalMillis = 120;
        private long alpacaMinIntervalMillis = 310;
        private long connectTimeoutMillis = 5000;
        private long readTimeoutMillis = 20000;

        public int getMaxAttempts() { return maxAttempts; }
        public void setMaxAttempts(int v) { this.maxAttempts = v; }
        public long getBackoffMillis() { return backoffMillis; }
        public void setBackoffMillis(long v) { this.backoffMillis = v; }
        public long getSecMinIntervalMillis() { return secMinIntervalMillis; }
        public void setSecMinIntervalMillis(long v) { this.secMinIntervalMillis = v; }
        public long getAlpacaMinIntervalMillis() { return alpacaMinIntervalMillis; }
        public void setAlpacaMinIntervalMillis(long v) { this.alpacaMinIntervalMillis = v; }
        public long getConnectTimeoutMillis() { return connectTimeoutMillis; }
        public void setConnectTimeoutMillis(long v) { this.connectTimeoutMillis = v; }
        public long getReadTimeoutMillis() { return readTimeoutMillis; }
        public void setReadTimeoutMillis(long v) { this.readTimeoutMillis = v; }
    }

    public Mode getMode() { return mode; }
    public void setMode(Mode mode) { this.mode = mode; }
    public List<String> getBenchmarks() { return benchmarks; }
    public void setBenchmarks(List<String> benchmarks) { this.benchmarks = benchmarks; }
    public Alpaca getAlpaca() { return alpaca; }
    public void setAlpaca(Alpaca alpaca) { this.alpaca = alpaca; }
    public Sec getSec() { return sec; }
    public void setSec(Sec sec) { this.sec = sec; }
    public Http getHttp() { return http; }
    public void setHttp(Http http) { this.http = http; }
}
