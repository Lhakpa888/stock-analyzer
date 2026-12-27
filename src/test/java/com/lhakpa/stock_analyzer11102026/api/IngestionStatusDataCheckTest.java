package com.lhakpa.stock_analyzer11102026.api;

import com.lhakpa.stock_analyzer11102026.application.ProviderGateway;
import com.lhakpa.stock_analyzer11102026.ingestion.IngestionRunner;
import com.lhakpa.stock_analyzer11102026.ingestion.PriceBarStore;
import com.lhakpa.stock_analyzer11102026.provider.ProviderNotConfiguredException;
import com.lhakpa.stock_analyzer11102026.provider.demo.DemoFundamentalsProvider;
import com.lhakpa.stock_analyzer11102026.provider.demo.DemoInstitutionalDataProvider;
import com.lhakpa.stock_analyzer11102026.provider.demo.DemoMarketDataProvider;
import com.lhakpa.stock_analyzer11102026.provider.sec.SecCompanyFactsParser;
import com.lhakpa.stock_analyzer11102026.provider.sec.SecEdgarFundamentalsProvider;
import com.lhakpa.stock_analyzer11102026.provider.support.ResilientExecutor;
import org.junit.jupiter.api.Test;
import org.mockito.Answers;
import org.springframework.web.client.RestClient;

import java.time.Clock;
import java.time.Duration;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;

/** Task 14: the Ingestion tab's data check says whether SEC_USER_AGENT is set, never its value. */
class IngestionStatusDataCheckTest {

    final Clock clock = Clock.systemUTC();

    SecEdgarFundamentalsProvider sec(String userAgent) {
        return new SecEdgarFundamentalsProvider(RestClient.create(), "https://sec.test/t", "https://sec.test/f",
                userAgent, new ResilientExecutor("SEC EDGAR", 1, Duration.ZERO, Duration.ZERO, ms -> { },
                System::nanoTime), new SecCompanyFactsParser(), clock);
    }

    IngestionController controller(ProviderGateway gateway) {
        return new IngestionController(mock(IngestionRunner.class, Answers.RETURNS_MOCKS), mock(PriceBarStore.class), gateway);
    }

    @Test
    @SuppressWarnings("unchecked")
    void missingUserAgentShowsNotSetAndTheLastError() {
        SecEdgarFundamentalsProvider sec = sec("");
        assertThatThrownBy(() -> sec.fundamentals("AAPL")).isInstanceOf(ProviderNotConfiguredException.class);

        Map<String, Object> status = controller(new ProviderGateway(new DemoMarketDataProvider(clock), sec,
                new DemoInstitutionalDataProvider(clock))).status();

        Map<String, Object> check = (Map<String, Object>) status.get("sec");
        assertThat(check).containsEntry("used", true).containsEntry("userAgent", "not set");
        assertThat((String) check.get("lastError")).contains("SEC_USER_AGENT");
        assertThat(check.get("lastSuccessAt")).isNull();
    }

    @Test
    @SuppressWarnings("unchecked")
    void aSetUserAgentIsShownAsSetAndItsValueNeverAppears() {
        Map<String, Object> status = controller(new ProviderGateway(new DemoMarketDataProvider(clock),
                sec("My App me@example.com"), new DemoInstitutionalDataProvider(clock))).status();

        Map<String, Object> check = (Map<String, Object>) status.get("sec");
        assertThat(check).containsEntry("userAgent", "set");
        assertThat(status.toString()).doesNotContain("me@example.com").doesNotContain("My App");
    }

    @Test
    @SuppressWarnings("unchecked")
    void demoModeSaysTheSecIsNotUsed() {
        Map<String, Object> status = controller(new ProviderGateway(new DemoMarketDataProvider(clock),
                new DemoFundamentalsProvider(clock), new DemoInstitutionalDataProvider(clock))).status();

        assertThat((Map<String, Object>) status.get("sec")).containsEntry("used", false);
    }
}
