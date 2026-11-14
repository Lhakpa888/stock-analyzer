package com.lhakpa.stock_analyzer11102026.provider.alpaca;

import com.lhakpa.stock_analyzer11102026.domain.DataSourceInfo;
import com.lhakpa.stock_analyzer11102026.domain.PriceBar;
import com.lhakpa.stock_analyzer11102026.domain.PriceSeries;
import com.lhakpa.stock_analyzer11102026.domain.Timeframe;
import com.lhakpa.stock_analyzer11102026.provider.MarketDataProvider;
import com.lhakpa.stock_analyzer11102026.provider.ProviderUnavailableException;
import com.lhakpa.stock_analyzer11102026.provider.TickerNotFoundException;
import com.lhakpa.stock_analyzer11102026.provider.support.HttpErrors;
import com.lhakpa.stock_analyzer11102026.provider.support.ResilientExecutor;
import org.springframework.web.client.RestClient;
import org.springframework.web.util.UriComponentsBuilder;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.TreeMap;

/** Alpaca Market Data v2 daily bars with {@code adjustment=all} (split and dividend adjusted). */
public class AlpacaMarketDataProvider implements MarketDataProvider {

    private static final String NAME = "Alpaca Market Data";
    private static final ZoneId NY = ZoneId.of("America/New_York");

    private final RestClient client;
    private final String baseUrl;
    private final String keyId;
    private final String secret;
    private final String feed;
    private final ResilientExecutor executor;
    private final Clock clock;
    private final JsonMapper mapper = JsonMapper.builder().build();

    public AlpacaMarketDataProvider(RestClient client, String baseUrl, String keyId, String secret, String feed,
                                    ResilientExecutor executor, Clock clock) {
        this.client = client;
        this.baseUrl = baseUrl;
        this.keyId = keyId;
        this.secret = secret;
        this.feed = feed;
        this.executor = executor;
        this.clock = clock;
    }

    @Override
    public PriceSeries dailyBars(String symbol, LocalDate from, LocalDate to) {
        if (keyId == null || keyId.isBlank() || secret == null || secret.isBlank()) {
            throw new ProviderUnavailableException("Alpaca credentials missing; set ALPACA_API_KEY and ALPACA_API_SECRET");
        }
        String sym = symbol.toUpperCase();
        TreeMap<LocalDate, PriceBar> bars = new TreeMap<>();
        String pageToken = null;
        int pages = 0;
        do {
            UriComponentsBuilder uri = UriComponentsBuilder.fromUriString(baseUrl)
                    .path("/v2/stocks/{symbol}/bars")
                    .queryParam("timeframe", "1Day")
                    .queryParam("start", from.toString())
                    .queryParam("end", to.toString())
                    .queryParam("adjustment", "all")
                    .queryParam("feed", feed)
                    .queryParam("limit", 10000);
            if (pageToken != null) {
                uri.queryParam("page_token", pageToken);
            }
            String url = uri.buildAndExpand(sym).toUriString();
            String body = executor.call(() -> HttpErrors.translate(NAME, sym, () -> client.get().uri(url)
                    .header("APCA-API-KEY-ID", keyId)
                    .header("APCA-API-SECRET-KEY", secret)
                    .retrieve().body(String.class)));
            JsonNode root = mapper.readTree(body);
            for (JsonNode b : root.path("bars")) {
                LocalDate date = Instant.parse(b.path("t").asString()).atZone(NY).toLocalDate();
                bars.put(date, new PriceBar(date, b.path("o").asDouble(), b.path("h").asDouble(), b.path("l").asDouble(),
                        b.path("c").asDouble(), b.path("v").asLong()));
            }
            JsonNode next = root.path("next_page_token");
            pageToken = next.isNull() || next.isMissingNode() || next.asString("").isBlank() ? null : next.asString();
        } while (pageToken != null && ++pages < 50);

        if (bars.isEmpty()) {
            throw new TickerNotFoundException(sym, NAME);
        }
        List<PriceBar> list = new ArrayList<>(bars.values());
        DataSourceInfo src = new DataSourceInfo(NAME + " (" + feed + " feed, adjustment=all)", clock.instant(),
                list.get(list.size() - 1).date(), false,
                "IEX feed covers a subset of consolidated volume; volume-based metrics are relative, not absolute");
        return new PriceSeries(sym, Timeframe.DAILY, list, src);
    }

    @Override
    public String name() {
        return NAME;
    }
}
