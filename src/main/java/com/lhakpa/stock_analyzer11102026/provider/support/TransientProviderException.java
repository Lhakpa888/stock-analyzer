package com.lhakpa.stock_analyzer11102026.provider.support;

/** A failure worth retrying (HTTP 429/5xx, I/O). */
public class TransientProviderException extends RuntimeException {

    public TransientProviderException(String message, Throwable cause) {
        super(message, cause);
    }
}
