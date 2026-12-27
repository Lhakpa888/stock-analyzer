package com.lhakpa.stock_analyzer11102026.config;

import com.lhakpa.stock_analyzer11102026.application.ProviderGateway;
import com.lhakpa.stock_analyzer11102026.provider.alpaca.AlpacaUniverseProvider;
import com.lhakpa.stock_analyzer11102026.provider.support.ResilientExecutor;
import org.junit.jupiter.api.Test;

import java.time.Clock;

import static org.assertj.core.api.Assertions.assertThat;

/** Alpaca's rate limit is per account, so every Alpaca client must throttle through one executor. */
class AlpacaExecutorSharingTest {

    static Object executorOf(Object provider) throws Exception {
        var f = provider.getClass().getDeclaredField("executor");
        f.setAccessible(true);
        return f.get(provider);
    }

    @Test
    void marketDataScanUniverseAndIngestionUniverseShareOneAlpacaRateLimiter() throws Exception {
        DataProperties data = new DataProperties();
        data.setMode(DataProperties.Mode.LIVE);
        AppConfig cfg = new AppConfig();
        ResilientExecutor shared = cfg.alpacaExecutor(data);

        ProviderGateway gateway = cfg.providerGateway(data, Clock.systemUTC(), shared,
                cfg.secExecutor(data), null);
        Object scanUniverse = cfg.universeProvider(data, new ScanProperties(), Clock.systemUTC(), shared);
        Object ingestionUniverse = AppConfig.alpacaUniverse(data,
                new AlpacaUniverseProvider.Selection(null, null, 100, 200), shared);

        assertThat(executorOf(gateway.marketProvider())).isSameAs(shared);
        assertThat(executorOf(scanUniverse)).isSameAs(shared);
        assertThat(executorOf(ingestionUniverse)).isSameAs(shared);
    }
}
