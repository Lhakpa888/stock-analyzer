package com.lhakpa.stock_analyzer11102026.trading;

import com.lhakpa.stock_analyzer11102026.config.DataProperties;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.boot.env.PropertiesPropertySourceLoader;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.MapPropertySource;
import org.springframework.core.io.ClassPathResource;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class TradingPropertiesTest {

    @Configuration
    @EnableConfigurationProperties(TradingProperties.class)
    static class Cfg { }

    /** application.properties plus the given environment; the developer's own secret.env is not read. */
    static ApplicationContextRunner with(Map<String, Object> env) {
        return new ApplicationContextRunner().withUserConfiguration(Cfg.class).withInitializer(ctx -> {
            var sources = ctx.getEnvironment().getPropertySources();
            sources.addFirst(new MapPropertySource("env", env));
            try {
                new PropertiesPropertySourceLoader().load("app", new ClassPathResource("application.properties"))
                        .forEach(sources::addLast);
            } catch (java.io.IOException e) {
                throw new java.io.UncheckedIOException(e);
            }
        });
    }

    @Test
    void defaultsToPracticeWithAThousandDollarCap() {
        with(Map.of()).run(ctx -> {
            TradingProperties p = ctx.getBean(TradingProperties.class);
            assertThat(p.getMode()).isEqualTo(TradingMode.PRACTICE);
            assertThat(p.getMaxOrderUsd()).isEqualByComparingTo("1000");
        });
    }

    @Test
    void blankSettingsKeepTheDefaults() {
        with(Map.of("TRADING_MODE", "", "MAX_ORDER_USD", "")).run(ctx -> {
            TradingProperties p = ctx.getBean(TradingProperties.class);
            assertThat(p.getMode()).isEqualTo(TradingMode.PRACTICE);
            assertThat(p.getMaxOrderUsd()).isEqualByComparingTo("1000");
        });
    }

    @Test
    void readsTheNewSettings() {
        with(Map.of("TRADING_MODE", "REAL", "MAX_ORDER_USD", "250", "ALPACA_LIVE_API_KEY", "k",
                "ALPACA_LIVE_API_SECRET", "s")).run(ctx -> {
            TradingProperties p = ctx.getBean(TradingProperties.class);
            assertThat(p.getMode()).isEqualTo(TradingMode.REAL);
            assertThat(p.getMaxOrderUsd()).isEqualByComparingTo("250");
            assertThat(p.getLiveKeyId()).isEqualTo("k");
            assertThat(p.getLiveSecret()).isEqualTo("s");
        });
    }

    @Test
    void anUnknownModeStopsTheAppFromStarting() {
        with(Map.of("TRADING_MODE", "LIVE")).run(ctx -> assertThat(ctx).hasFailed());
    }

    // ── when trading is off ──────────────────────────────────────────────────

    static DataProperties data(DataProperties.Mode mode, String key, String secret) {
        DataProperties d = new DataProperties();
        d.setMode(mode);
        d.getAlpaca().setKeyId(key);
        d.getAlpaca().setSecret(secret);
        return d;
    }

    static TradingProperties trading(TradingMode mode) {
        TradingProperties t = new TradingProperties();
        t.setMode(mode);
        return t;
    }

    @Test
    void saysWhyTradingIsOff() {
        DataProperties live = data(DataProperties.Mode.LIVE, "k", "s");
        assertThat(trading(TradingMode.PRACTICE).offReason(live, "127.0.0.1")).isNull();
        assertThat(trading(TradingMode.PRACTICE).offReason(live, "localhost")).isNull();
        assertThat(trading(TradingMode.PRACTICE).offReason(live, "::1")).isNull();

        assertThat(trading(TradingMode.PRACTICE).offReason(data(DataProperties.Mode.DEMO, "k", "s"), "127.0.0.1"))
                .contains("DATA_MODE=DEMO");
        assertThat(trading(TradingMode.OFF).offReason(live, "127.0.0.1")).contains("TRADING_MODE=OFF");
        for (String open : new String[]{"0.0.0.0", "192.168.1.20", "", null, "::"}) {
            assertThat(trading(TradingMode.PRACTICE).offReason(live, open)).as("address %s", open)
                    .contains("SERVER_ADDRESS");
        }
        assertThat(trading(TradingMode.PRACTICE).offReason(data(DataProperties.Mode.LIVE, "", ""), "127.0.0.1"))
                .contains("ALPACA_API_KEY");
    }

    @Test
    void realModeNeedsItsOwnKeysAndNeverFallsBackToTheDataKeys() {
        DataProperties live = data(DataProperties.Mode.LIVE, "k", "s");
        TradingProperties real = trading(TradingMode.REAL);
        assertThat(real.offReason(live, "127.0.0.1")).contains("ALPACA_LIVE_API_KEY");
        real.setLiveKeyId("lk");
        assertThat(real.offReason(live, "127.0.0.1")).contains("ALPACA_LIVE_API_SECRET");
        real.setLiveSecret("ls");
        assertThat(real.offReason(live, "127.0.0.1")).isNull();
    }

    @Test
    void aKeyWithAnImpossibleCharacterTurnsTradingOffWithoutShowingIt() {
        // Java would refuse to send it and put the whole key in its error message
        for (String bad : new String[]{"sec\u200bret", "sec\nret", "sec ret"}) {
            assertThat(trading(TradingMode.PRACTICE).offReason(data(DataProperties.Mode.LIVE, "k", bad), "127.0.0.1"))
                    .contains("ALPACA_API_SECRET").doesNotContain(bad);
            TradingProperties real = trading(TradingMode.REAL);
            real.setLiveKeyId(bad);
            real.setLiveSecret("ls");
            assertThat(real.offReason(data(DataProperties.Mode.LIVE, "k", "s"), "127.0.0.1"))
                    .contains("ALPACA_LIVE_API_KEY").doesNotContain(bad);
            real.setLiveKeyId("lk"); // prices still come from the data keys
            assertThat(real.offReason(data(DataProperties.Mode.LIVE, "k", bad), "127.0.0.1"))
                    .contains("ALPACA_API_SECRET").doesNotContain(bad);
        }
    }
}
