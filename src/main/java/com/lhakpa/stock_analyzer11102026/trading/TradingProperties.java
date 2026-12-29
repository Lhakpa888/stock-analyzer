package com.lhakpa.stock_analyzer11102026.trading;

import com.lhakpa.stock_analyzer11102026.config.DataProperties;
import org.springframework.boot.context.properties.ConfigurationProperties;

import java.math.BigDecimal;
import java.net.InetAddress;
import java.net.UnknownHostException;

/** Trading settings. REAL uses its own keys, so the data keys can never place a real order. */
@ConfigurationProperties(prefix = "app.trading")
public class TradingProperties {

    private TradingMode mode = TradingMode.PRACTICE;
    private String liveKeyId = "";
    private String liveSecret = "";
    private BigDecimal maxOrderUsd = new BigDecimal("1000");

    /** Why no order can be placed, or null when trading is on. */
    String offReason(DataProperties data, String serverAddress) {
        if (data.getMode() == DataProperties.Mode.DEMO) {
            return "Trading is off because DATA_MODE=DEMO shows made-up prices.";
        }
        if (mode == TradingMode.OFF) {
            return "Trading is off because TRADING_MODE=OFF.";
        }
        if (!isLoopback(serverAddress)) {
            return "Trading is off because other computers can reach this app, and it has no login. "
                    + "Remove SERVER_ADDRESS (or set it to 127.0.0.1) and restart.";
        }
        String live = mode != TradingMode.REAL ? null
                : keyProblem(liveKeyId, "ALPACA_LIVE_API_KEY", liveSecret, "ALPACA_LIVE_API_SECRET");
        return live != null ? live : keyProblem(data.getAlpaca().getKeyId(), "ALPACA_API_KEY",
                data.getAlpaca().getSecret(), "ALPACA_API_SECRET"); // REAL reads prices with these
    }

    private static String keyProblem(String key, String keyName, String secret, String secretName) {
        String name = key == null || key.isBlank() ? keyName : secret == null || secret.isBlank() ? secretName : null;
        if (name != null) {
            return "Trading is off because " + name + " is not set. Add it to secret.env and restart.";
        }
        // Java refuses to send such a key and repeats all of it in the error message
        name = !sendable(key) ? keyName : !sendable(secret) ? secretName : null;
        return name == null ? null : "Trading is off because " + name + " contains a space or another character that "
                + "cannot be part of a key. Copy it into secret.env again and restart.";
    }

    private static boolean sendable(String key) {
        return key.chars().allMatch(c -> c > ' ' && c < 127);
    }

    private static boolean isLoopback(String address) {
        if (address == null || address.isBlank()) {
            return false; // no address means the server listens on every network interface
        }
        try {
            return InetAddress.getByName(address).isLoopbackAddress();
        } catch (UnknownHostException e) {
            return false;
        }
    }

    public TradingMode getMode() { return mode; }
    /** A blank TRADING_MODE keeps the default. */
    public void setMode(TradingMode v) { this.mode = v == null ? TradingMode.PRACTICE : v; }
    public String getLiveKeyId() { return liveKeyId; }
    public void setLiveKeyId(String v) { this.liveKeyId = v; }
    public String getLiveSecret() { return liveSecret; }
    public void setLiveSecret(String v) { this.liveSecret = v; }
    public BigDecimal getMaxOrderUsd() { return maxOrderUsd; }
    /** A blank MAX_ORDER_USD keeps the default. */
    public void setMaxOrderUsd(BigDecimal v) { this.maxOrderUsd = v == null ? new BigDecimal("1000") : v; }
}
