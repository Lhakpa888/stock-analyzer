package com.lhakpa.stock_analyzer11102026.provider.sec;

import com.lhakpa.stock_analyzer11102026.domain.FundamentalsSnapshot;
import com.lhakpa.stock_analyzer11102026.provider.FundamentalsProvider;
import com.lhakpa.stock_analyzer11102026.provider.ProviderUnavailableException;
import com.lhakpa.stock_analyzer11102026.provider.TickerNotFoundException;
import com.lhakpa.stock_analyzer11102026.provider.support.HttpErrors;
import com.lhakpa.stock_analyzer11102026.provider.support.ResilientExecutor;
import org.springframework.http.HttpHeaders;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.json.JsonMapper;

import java.time.Clock;
import java.util.Map;

/**
 * SEC EDGAR fundamentals. SEC fair-access policy: descriptive User-Agent with contact e-mail, at most 10 requests/second.
 */
public class SecEdgarFundamentalsProvider implements FundamentalsProvider {

    private static final String NAME = "SEC EDGAR";
    private final RestClient client;
    private final String tickersUrl;
    private final String companyFactsBaseUrl;
    private final String userAgent;
    private final ResilientExecutor executor;
    private final SecCompanyFactsParser parser;
    private final Clock clock;
    private final JsonMapper mapper = JsonMapper.builder().build();
    private volatile Map<String, String> tickerToCik;

    public SecEdgarFundamentalsProvider(RestClient client, String tickersUrl, String companyFactsBaseUrl, String userAgent,
                                        ResilientExecutor executor, SecCompanyFactsParser parser, Clock clock) {
        this.client = client;
        this.tickersUrl = tickersUrl;
        this.companyFactsBaseUrl = companyFactsBaseUrl;
        this.userAgent = userAgent;
        this.executor = executor;
        this.parser = parser;
        this.clock = clock;
    }

    @Override
    public FundamentalsSnapshot fundamentals(String ticker) {
        if (userAgent == null || userAgent.isBlank()) {
            throw new ProviderUnavailableException(
                    "SEC EDGAR requires a User-Agent with contact e-mail; set SEC_USER_AGENT");
        }
        String t = ticker.toUpperCase();
        String cik = cikMap().get(t);
        if (cik == null) {
            throw new TickerNotFoundException(t, NAME);
        }
        String body = get(companyFactsBaseUrl + "/CIK" + cik + ".json", t);
        return parser.parse(mapper.readTree(body), t, clock.instant());
    }

    @Override
    public String name() {
        return NAME;
    }

    private Map<String, String> cikMap() {
        Map<String, String> m = tickerToCik;
        if (m == null) {
            m = parser.parseTickerMap(mapper.readTree(get(tickersUrl, "*")));
            tickerToCik = m;
        }
        return m;
    }

    private String get(String url, String ticker) {
        return executor.call(() -> HttpErrors.translate(NAME, ticker, () -> client.get().uri(url)
                .header(HttpHeaders.USER_AGENT, userAgent)
                .retrieve().body(String.class)));
    }
}
