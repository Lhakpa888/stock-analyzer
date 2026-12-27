package com.lhakpa.stock_analyzer11102026.thirteenf;

import com.lhakpa.stock_analyzer11102026.provider.support.ResilientExecutor;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.ExpectedCount;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.content;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.headerDoesNotExist;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

class OpenFigiCusipMapperTest {

    static final String URL = "https://api.openfigi.com/v3/mapping";

    RestClient.Builder builder = RestClient.builder();
    MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();

    OpenFigiCusipMapper mapper(String apiKey) {
        return new OpenFigiCusipMapper(builder.build(), URL, apiKey,
                new ResilientExecutor("OpenFIGI", 3, Duration.ZERO, Duration.ZERO, ms -> { }, System::nanoTime));
    }

    static String found(String ticker, String name) {
        return "{\"data\":[{\"figi\":\"BBG000B9XRY4\",\"ticker\":\"" + ticker + "\",\"name\":\"" + name
                + "\",\"exchCode\":\"US\",\"securityType\":\"Common Stock\",\"marketSector\":\"Equity\"}]}";
    }

    @Test
    void mapsFoundAndNotFoundCusipsAndRestrictsToUsListings() {
        server.expect(requestTo(URL)).andExpect(method(org.springframework.http.HttpMethod.POST))
                .andExpect(headerDoesNotExist("X-OPENFIGI-APIKEY"))
                .andExpect(content().json("[{\"idType\":\"ID_CUSIP\",\"idValue\":\"037833100\",\"exchCode\":\"US\"},"
                        + "{\"idType\":\"ID_CUSIP\",\"idValue\":\"999999999\",\"exchCode\":\"US\"}]"))
                .andRespond(withSuccess("[" + found("AAPL", "APPLE INC") + ",{\"warning\":\"No identifier found.\"}]",
                        MediaType.APPLICATION_JSON));

        Map<String, OpenFigiCusipMapper.Mapping> m = mapper(null).map(List.of("037833100", "999999999"));

        assertThat(m.get("037833100").ticker()).isEqualTo("AAPL");
        assertThat(m.get("037833100").name()).isEqualTo("APPLE INC");
        assertThat(m.get("999999999").ticker()).isNull(); // cached as not found, never guessed
        server.verify();
    }

    @Test
    void shareClassSlashBecomesDotToMatchAppTickers() {
        server.expect(requestTo(URL)).andRespond(withSuccess("[" + found("BRK/B", "BERKSHIRE HATHAWAY INC-CL B") + "]",
                MediaType.APPLICATION_JSON));
        assertThat(mapper(null).map(List.of("084670702")).get("084670702").ticker()).isEqualTo("BRK.B");
    }

    @Test
    void withoutAKeyRequestsCarryAtMostTenCusips() {
        List<String> cusips = IntStream.range(0, 12).mapToObj(i -> String.format("%09d", i)).toList();
        String ten = "[" + String.join(",", java.util.Collections.nCopies(10, "{\"warning\":\"No identifier found.\"}")) + "]";
        String two = "[{\"warning\":\"x\"},{\"warning\":\"x\"}]";
        server.expect(requestTo(URL)).andRespond(withSuccess(ten, MediaType.APPLICATION_JSON));
        server.expect(requestTo(URL)).andRespond(withSuccess(two, MediaType.APPLICATION_JSON));
        assertThat(mapper(null).map(cusips)).hasSize(12);
        server.verify();
    }

    @Test
    void withAKeyTheHeaderIsSentAndUpToOneHundredPerRequest() {
        List<String> cusips = IntStream.range(0, 12).mapToObj(i -> String.format("%09d", i)).toList();
        String twelve = "[" + String.join(",", java.util.Collections.nCopies(12, "{\"warning\":\"x\"}")) + "]";
        server.expect(ExpectedCount.once(), requestTo(URL)).andExpect(header("X-OPENFIGI-APIKEY", "k123"))
                .andRespond(withSuccess(twelve, MediaType.APPLICATION_JSON));
        assertThat(mapper("k123").map(cusips)).hasSize(12);
        server.verify();
    }

    @Test
    void rateLimitedRequestIsRetried() {
        server.expect(requestTo(URL)).andRespond(withStatus(HttpStatus.TOO_MANY_REQUESTS));
        server.expect(requestTo(URL)).andRespond(withSuccess("[" + found("AAPL", "APPLE INC") + "]",
                MediaType.APPLICATION_JSON));
        assertThat(mapper(null).map(List.of("037833100")).get("037833100").ticker()).isEqualTo("AAPL");
        server.verify();
    }
}
