package com.lhakpa.stock_analyzer11102026.application;

public class InsufficientDataException extends RuntimeException {

    public InsufficientDataException(String message) {
        super(message);
    }
}
