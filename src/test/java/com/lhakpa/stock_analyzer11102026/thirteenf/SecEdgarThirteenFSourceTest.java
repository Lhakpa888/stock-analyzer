package com.lhakpa.stock_analyzer11102026.thirteenf;

import com.lhakpa.stock_analyzer11102026.provider.support.ResilientExecutor;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

import java.time.Duration;
import java.time.LocalDate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

class SecEdgarThirteenFSourceTest {

    static final String UA = "Test app test@example.com";

    RestClient.Builder builder = RestClient.builder();
    MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();

    SecEdgarThirteenFSource source(String ua) {
        return new SecEdgarThirteenFSource(builder.build(), "https://data.sec.gov/submissions",
                "https://www.sec.gov/Archives/edgar/data", ua, new ThirteenFParser(),
                new ResilientExecutor("SEC 13F", 2, Duration.ZERO, Duration.ZERO, ms -> { }, System::nanoTime));
    }

    @Test
    void submissionsUseTheZeroPaddedCikAndUserAgent() {
        server.expect(requestTo("https://data.sec.gov/submissions/CIK0001067983.json"))
                .andExpect(header("User-Agent", UA))
                .andRespond(withSuccess(new ClassPathResource("sec13f/brk-submissions.json"), MediaType.APPLICATION_JSON));
        var s = source(UA).submissions("1067983");
        assertThat(s.name()).isEqualTo("BERKSHIRE HATHAWAY INC");
        assertThat(s.filings().get(0).periodOfReport()).isEqualTo(LocalDate.of(2026, 9, 30));
        server.verify();
    }

    @Test
    void documentsFetchIndexThenCoverThenInformationTable() {
        String base = "https://www.sec.gov/Archives/edgar/data/1067983/000119312526463399/";
        server.expect(requestTo(base + "index.json")).andExpect(header("User-Agent", UA))
                .andRespond(withSuccess(new ClassPathResource("sec13f/brk-2026q3-index.json"), MediaType.APPLICATION_JSON));
        server.expect(requestTo(base + "primary_doc.xml"))
                .andRespond(withSuccess(new ClassPathResource("sec13f/brk-2026q3-primary.xml"), MediaType.APPLICATION_XML));
        server.expect(requestTo(base + "60471.xml"))
                .andRespond(withSuccess(new ClassPathResource("sec13f/brk-2026q3-infotable.xml"), MediaType.APPLICATION_XML));

        var docs = source(UA).documents("0001067983", "0001193125-26-463399");
        assertThat(docs.primaryXml()).contains("reportCalendarOrQuarter");
        assertThat(docs.infoTableXml()).contains("informationTable");
        server.verify();
    }

    @Test
    void missingUserAgentIsRefusedBeforeAnyRequest() {
        assertThatThrownBy(() -> source(" ").submissions("1067983"))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("SEC_USER_AGENT");
    }
}
