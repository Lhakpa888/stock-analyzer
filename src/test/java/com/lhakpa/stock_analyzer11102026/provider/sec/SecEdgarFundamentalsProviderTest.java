package com.lhakpa.stock_analyzer11102026.provider.sec;

import com.lhakpa.stock_analyzer11102026.domain.FinancialFact.Metric;
import com.lhakpa.stock_analyzer11102026.domain.FundamentalsSnapshot;
import com.lhakpa.stock_analyzer11102026.provider.ProviderUnavailableException;
import com.lhakpa.stock_analyzer11102026.provider.TickerNotFoundException;
import com.lhakpa.stock_analyzer11102026.provider.support.ResilientExecutor;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.ExpectedCount;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

import java.time.Clock;
import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

class SecEdgarFundamentalsProviderTest {

    static final String TICKERS = "https://sec.example/files/company_tickers.json";
    static final String FACTS = "https://data.sec.example/api/xbrl/companyfacts";
    static final String TICKER_JSON = "{\"0\":{\"cik_str\":1234567,\"ticker\":\"SMPL\",\"title\":\"Sample Corp\"}}";

    MockRestServiceServer server;
    RestClient client;

    @BeforeEach
    void setUp() {
        RestClient.Builder builder = RestClient.builder();
        server = MockRestServiceServer.bindTo(builder).build();
        client = builder.build();
    }

    SecEdgarFundamentalsProvider provider(String userAgent) {
        return new SecEdgarFundamentalsProvider(client, TICKERS, FACTS, userAgent,
                new ResilientExecutor("SEC EDGAR", 2, Duration.ZERO, Duration.ZERO, ms -> { }, System::nanoTime),
                new SecCompanyFactsParser(), Clock.systemUTC());
    }

    @Test
    void resolvesCikAndParsesCompanyFactsWithUserAgent() {
        server.expect(requestTo(TICKERS)).andExpect(header("User-Agent", "Test app test@example.com"))
                .andRespond(withSuccess(TICKER_JSON, MediaType.APPLICATION_JSON));
        server.expect(requestTo(FACTS + "/CIK0001234567.json"))
                .andRespond(withSuccess(new ClassPathResource("sec/companyfacts-sample.json"), MediaType.APPLICATION_JSON));

        FundamentalsSnapshot s = provider("Test app test@example.com").fundamentals("smpl");

        assertThat(s.ticker()).isEqualTo("SMPL");
        assertThat(s.quarterly(Metric.EPS_DILUTED)).hasSize(5);
        server.verify();
    }

    @Test
    void unknownTickerThrowsNotFound() {
        server.expect(requestTo(TICKERS)).andRespond(withSuccess(TICKER_JSON, MediaType.APPLICATION_JSON));
        assertThatThrownBy(() -> provider("ua x@y.z").fundamentals("NOPE")).isInstanceOf(TickerNotFoundException.class);
    }

    @Test
    void secOutageBecomesProviderUnavailable() {
        server.expect(ExpectedCount.times(2), requestTo(TICKERS)).andRespond(withStatus(HttpStatus.BAD_GATEWAY));
        assertThatThrownBy(() -> provider("ua x@y.z").fundamentals("SMPL"))
                .isInstanceOf(ProviderUnavailableException.class);
    }

    @Test
    void requiresUserAgentPerSecFairAccessPolicy() {
        assertThatThrownBy(() -> provider(" ").fundamentals("SMPL"))
                .isInstanceOf(ProviderUnavailableException.class).hasMessageContaining("SEC_USER_AGENT");
    }

    @Test
    void shareClassTickerFromAlpacaMatchesTheSecDashSpelling() {
        server.expect(requestTo(TICKERS)).andRespond(withSuccess(
                "{\"0\":{\"cik_str\":1067983,\"ticker\":\"BRK-B\",\"title\":\"Berkshire Hathaway\"}}",
                MediaType.APPLICATION_JSON));
        server.expect(requestTo(FACTS + "/CIK0001067983.json"))
                .andRespond(withSuccess(new ClassPathResource("sec/companyfacts-sample.json"), MediaType.APPLICATION_JSON));

        FundamentalsSnapshot s = provider("ua x@y.z").fundamentals("BRK.B");

        assertThat(s.ticker()).isEqualTo("BRK.B");
        assertThat(s.quarterly(Metric.EPS_DILUTED)).isNotEmpty();
        server.verify();
    }

    @Test
    void healthSaysWhetherTheUserAgentIsSetWithoutShowingIt() {
        assertThat(provider(" ").health().orElseThrow().configured()).isFalse();
        var h = provider("Secret Name secret@example.com").health().orElseThrow();
        assertThat(h.configured()).isTrue();
        assertThat(h.requiredSetting()).isEqualTo("SEC_USER_AGENT");
        assertThat(h.toString()).doesNotContain("secret@example.com");
    }

    @Test
    void healthRecordsTheLastSuccessAndTheLastError() {
        SecEdgarFundamentalsProvider p = provider("ua x@y.z");
        server.expect(requestTo(TICKERS)).andRespond(withSuccess(TICKER_JSON, MediaType.APPLICATION_JSON));
        server.expect(requestTo(FACTS + "/CIK0001234567.json"))
                .andRespond(withSuccess(new ClassPathResource("sec/companyfacts-sample.json"), MediaType.APPLICATION_JSON));
        server.expect(ExpectedCount.times(2), requestTo(FACTS + "/CIK0001234567.json"))
                .andRespond(withStatus(HttpStatus.BAD_GATEWAY));

        p.fundamentals("SMPL");
        assertThat(p.health().orElseThrow().lastSuccessAt()).isNotNull();
        assertThat(p.health().orElseThrow().lastError()).isNull();

        assertThatThrownBy(() -> p.fundamentals("SMPL")).isInstanceOf(ProviderUnavailableException.class);
        assertThat(p.health().orElseThrow().lastError()).contains("SEC EDGAR");
        assertThat(p.health().orElseThrow().lastErrorAt()).isNotNull();
    }

    @Test
    void aMissingUserAgentIsRecordedAsTheLastError() {
        SecEdgarFundamentalsProvider p = provider("");
        assertThatThrownBy(() -> p.fundamentals("SMPL"))
                .isInstanceOf(com.lhakpa.stock_analyzer11102026.provider.ProviderNotConfiguredException.class);
        assertThat(p.health().orElseThrow().lastError()).contains("SEC_USER_AGENT");
    }
}
