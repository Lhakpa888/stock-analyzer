package com.lhakpa.stock_analyzer11102026.provider;

/** The provider could not deliver data (network failure, 5xx, rate limit, missing credentials). No values are fabricated. */
public class ProviderUnavailableException extends RuntimeException {

    public ProviderUnavailableException(String message, Throwable cause) {
        super(message, cause);
    }

    public ProviderUnavailableException(String message) {
        super(message);
    }
}
