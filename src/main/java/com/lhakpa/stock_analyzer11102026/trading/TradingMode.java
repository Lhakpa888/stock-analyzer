package com.lhakpa.stock_analyzer11102026.trading;

/** Which Alpaca account orders go to. The URL is fixed per mode and is never read from configuration. */
public enum TradingMode {
    OFF(null),
    PRACTICE("https://paper-api.alpaca.markets"),
    REAL("https://api.alpaca.markets");

    private final String url;

    TradingMode(String url) {
        this.url = url;
    }

    String url() {
        return url;
    }
}
