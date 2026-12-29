package com.lhakpa.stock_analyzer11102026.config;

import com.lhakpa.stock_analyzer11102026.api.ManagersController;
import com.lhakpa.stock_analyzer11102026.provider.support.ResilientExecutor;
import com.lhakpa.stock_analyzer11102026.thirteenf.SecThirteenFProvider;
import com.lhakpa.stock_analyzer11102026.thirteenf.ThirteenFLoader;
import com.lhakpa.stock_analyzer11102026.thirteenf.ThirteenFRunner;
import com.lhakpa.stock_analyzer11102026.thirteenf.ThirteenFStore;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Duration;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;

/** Task 18: a 13F load without SEC_USER_AGENT is rejected up front, not started and failed for every manager. */
class ThirteenFAvailabilityTest {

    final AppConfig config = new AppConfig();
    final ThirteenFStore store = mock(ThirteenFStore.class);
    final SecThirteenFProvider provider = mock(SecThirteenFProvider.class);
    final ResilientExecutor sec = ResilientExecutor.standard("SEC EDGAR", 1, Duration.ZERO, Duration.ZERO);

    static DataProperties data(DataProperties.Mode mode, String userAgent) {
        DataProperties d = new DataProperties();
        d.setMode(mode);
        d.getSec().setUserAgent(userAgent);
        return d;
    }

    ThirteenFLoader loader(DataProperties d) {
        return config.thirteenFLoader(d, sec, Clock.systemUTC(), store, provider, 8, "https://api.openfigi.com/v3/mapping", "");
    }

    ThirteenFRunner runner(ThirteenFLoader loader, DataProperties d) {
        return config.thirteenFRunner(Optional.ofNullable(loader), d);
    }

    @Test
    void liveModeWithoutSecUserAgentRejectsALoadWithAClearReason() {
        DataProperties d = data(DataProperties.Mode.LIVE, "  ");
        ThirteenFLoader loader = loader(d);
        ThirteenFRunner runner = runner(loader, d);
        ManagersController api = new ManagersController(store, provider, runner, Optional.ofNullable(loader));

        Map<String, Object> load = api.load();

        assertThat(loader).isNull();
        assertThat(runner.available()).isFalse();
        assertThat(load).containsEntry("accepted", false);
        assertThat((String) load.get("reason")).contains("SEC_USER_AGENT is not set");
        assertThat(runner.status().unavailableReason()).contains("SEC_USER_AGENT is not set");
        assertThatThrownBy(() -> api.add(new ManagersController.AddRequest("1067983")))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("SEC_USER_AGENT is not set");
    }

    @Test
    void demoModeSaysLoadingNeedsLiveMode() {
        DataProperties d = data(DataProperties.Mode.DEMO, "StockAnalyzer me@example.org");
        ThirteenFRunner runner = runner(loader(d), d);

        assertThat(runner.available()).isFalse();
        assertThat(runner.status().unavailableReason()).contains("LIVE data mode");
    }

    @Test
    void liveModeWithSecUserAgentCanLoad() {
        DataProperties d = data(DataProperties.Mode.LIVE, "StockAnalyzer me@example.org");
        ThirteenFRunner runner = runner(loader(d), d);

        assertThat(runner.available()).isTrue();
        assertThat(runner.status().unavailableReason()).isNull();
    }
}
