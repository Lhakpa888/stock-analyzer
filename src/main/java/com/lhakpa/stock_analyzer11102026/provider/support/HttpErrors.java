package com.lhakpa.stock_analyzer11102026.provider.support;

import com.lhakpa.stock_analyzer11102026.provider.ProviderUnavailableException;
import com.lhakpa.stock_analyzer11102026.provider.TickerNotFoundException;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClientResponseException;

import java.util.function.Supplier;

/** Maps HTTP client failures onto provider exceptions. */
public final class HttpErrors {

    private HttpErrors() {
    }

    public static <T> T translate(String provider, String ticker, Supplier<T> call) {
        try {
            return call.get();
        } catch (RestClientResponseException e) {
            int code = e.getStatusCode().value();
            if (code == 404 || code == 422) {
                throw new TickerNotFoundException(ticker, provider);
            }
            if (code == 429 || code >= 500) {
                throw new TransientProviderException(provider + " HTTP " + code, e);
            }
            if (code == 401 || code == 403) {
                throw new ProviderUnavailableException(provider + " rejected credentials or access (HTTP " + code + ")", e);
            }
            throw new ProviderUnavailableException(provider + " HTTP " + code, e);
        } catch (ResourceAccessException e) {
            throw new TransientProviderException(provider + " I/O error: " + e.getMessage(), e);
        }
    }
}
