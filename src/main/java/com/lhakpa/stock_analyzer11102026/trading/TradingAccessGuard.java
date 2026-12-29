package com.lhakpa.stock_analyzer11102026.trading;

import jakarta.servlet.http.HttpServletRequest;

import java.util.Collections;
import java.util.Set;
import java.util.stream.Stream;

/**
 * Keeps other web pages away from the trading endpoints. The app has no login, so any page open in the user's browser
 * could otherwise try to reach it.
 */
public class TradingAccessGuard {

    /** The request did not come from this app's own page. */
    public static class TradingAccessException extends RuntimeException {
        TradingAccessException(String message) {
            super(message);
        }
    }

    /** A page on another site cannot send a custom header without a permission this app never gives. */
    public static final String HEADER = "X-Stock-App-Trade";
    private static final Set<String> LOCAL_NAMES = Set.of("localhost", "127.0.0.1", "[::1]");
    private static final Set<String> LOCAL_ADDRESSES = Set.of("127.0.0.1", "::1", "::ffff:127.0.0.1");
    private static final Set<String> ORIGINS = Set.of("http://localhost:5173", "http://127.0.0.1:5173");

    public void check(HttpServletRequest request) {
        String host = request.getHeader("Host");
        String port = ":" + request.getLocalPort();
        if (host == null || LOCAL_NAMES.stream().noneMatch(name -> host.equalsIgnoreCase(name + port))) {
            throw new TradingAccessException("Trading works only from this computer.");
        }
        // the dev server forwards requests from this computer, so it names the caller (xfwd in vite.config.ts)
        if (Collections.list(request.getHeaders("X-Forwarded-For")).stream().flatMap(v -> Stream.of(v.split(",", -1)))
                .anyMatch(caller -> !LOCAL_ADDRESSES.contains(caller.strip()))) {
            throw new TradingAccessException("Trading works only from this computer.");
        }
        String origin = request.getHeader("Origin");
        // browsers leave Origin out of same-origin GET requests, and only GET requests change nothing
        boolean allowed = origin == null ? "GET".equals(request.getMethod()) : ORIGINS.contains(origin);
        if (!allowed) {
            throw new TradingAccessException("Trading works only from the app's own page. Open http://localhost:5173.");
        }
        if (!"1".equals(request.getHeader(HEADER))) {
            throw new TradingAccessException("Trading works only from the app's own page.");
        }
    }
}
