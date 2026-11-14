package com.lhakpa.stock_analyzer11102026.application;

public class InvalidTickerException extends RuntimeException {

    public InvalidTickerException(String message) {
        super(message);
    }
}
