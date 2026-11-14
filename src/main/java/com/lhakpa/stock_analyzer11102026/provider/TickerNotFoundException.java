package com.lhakpa.stock_analyzer11102026.provider;

public class TickerNotFoundException extends RuntimeException {

    public TickerNotFoundException(String ticker, String provider) {
        super("Ticker '" + ticker + "' not found by " + provider);
    }
}
