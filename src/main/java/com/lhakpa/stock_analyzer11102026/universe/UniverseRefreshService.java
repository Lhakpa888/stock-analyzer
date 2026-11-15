package com.lhakpa.stock_analyzer11102026.universe;

import com.lhakpa.stock_analyzer11102026.provider.ProviderUnavailableException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;

/**
 * Pulls the public symbol master (NASDAQ Trader daily directory) and index-constituent pages
 * (Wikipedia: S&P 500, Nasdaq-100) into the universe tables. Runs on demand and on the configured
 * schedule; each source is logged in {@code universe_refresh} for freshness reporting.
 */
public class UniverseRefreshService {

    public static final String SP500_PAGE = "https://en.wikipedia.org/wiki/List_of_S%26P_500_companies";
    public static final String NASDAQ100_PAGE = "https://en.wikipedia.org/wiki/Nasdaq-100";
    public static final String NASDAQ100_PAGE_DE = "https://de.wikipedia.org/wiki/NASDAQ-100";
    public static final String MASTER_URL =
            "https://www.nasdaqtrader.com/dynamic/symdir/nasdaqtraded.txt";

    private static final Logger log = LoggerFactory.getLogger(UniverseRefreshService.class);
    /** Candidate pages per index, tried in order — en-wiki dropped the NDX table; de-wiki still has it. */
    private static final Map<String, List<String>> INDEX_PAGES = Map.of(
            UniverseCatalog.SP500, List.of(SP500_PAGE),
            UniverseCatalog.NASDAQ100, List.of(NASDAQ100_PAGE, NASDAQ100_PAGE_DE));

    private final SymbolMasterStore store;
    private final HttpClient http;
    private final Clock clock;

    public UniverseRefreshService(SymbolMasterStore store, Clock clock) {
        this(store, HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(20)).build(), clock);
    }

    public UniverseRefreshService(SymbolMasterStore store, HttpClient http, Clock clock) {
        this.store = store;
        this.http = http;
        this.clock = clock;
    }

    /** Refreshes every source; returns per-source row counts. */
    public Map<String, Integer> refreshAll() {
        Map<String, Integer> out = new java.util.LinkedHashMap<>();
        out.put(NasdaqTradedParser.SOURCE, refreshMaster());
        for (var e : INDEX_PAGES.entrySet()) {
            out.put(e.getKey(), refreshIndex(e.getKey(), e.getValue()));
        }
        return out;
    }

    public int refreshMaster() {
        Instant started = clock.instant();
        NasdaqTradedParser.Result parsed =
                NasdaqTradedParser.parse(fetch(MASTER_URL, "text/plain"), started);
        if (parsed.symbols().isEmpty()) {
            throw new ProviderUnavailableException("nasdaqtrader.txt parsed to zero symbols");
        }
        store.upsertAll(parsed.symbols());
        int deactivated = store.deactivateMissing(NasdaqTradedParser.SOURCE,
                parsed.symbols().stream().map(SymbolMaster::symbol).toList(), started);
        store.logRefresh(NasdaqTradedParser.SOURCE, parsed.symbols().size(),
                "testIssuesSkipped=" + parsed.testIssuesSkipped() + " deactivated=" + deactivated,
                started, clock.instant());
        log.info("universe master refreshed: {} symbols ({} test issues skipped, {} deactivated)",
                parsed.symbols().size(), parsed.testIssuesSkipped(), deactivated);
        return parsed.symbols().size();
    }

    public int refreshIndex(String indexName, List<String> pageUrls) {
        ProviderUnavailableException last = null;
        for (String pageUrl : pageUrls) {
            try {
                return refreshIndex(indexName, pageUrl);
            } catch (ProviderUnavailableException e) {
                last = e;
            }
        }
        throw last == null ? new ProviderUnavailableException("no sources for " + indexName) : last;
    }

    public int refreshIndex(String indexName, String pageUrl) {
        Instant started = clock.instant();
        List<String> tickers = WikipediaConstituentsParser.tickers(fetch(pageUrl, "text/html"));
        if (tickers.isEmpty()) {
            throw new ProviderUnavailableException("no constituent table found at " + pageUrl);
        }
        String lang = java.net.URI.create(pageUrl).getHost().split("\\.")[0];
        store.reconcileConstituents(indexName, tickers, LocalDate.now(clock), "wikipedia:" + lang);
        store.logRefresh(indexName, tickers.size(), "constituents=" + tickers.size(),
                started, clock.instant());
        log.info("index {} refreshed: {} constituents", indexName, tickers.size());
        return tickers.size();
    }

    private String fetch(String url, String accept) {
        try {
            HttpRequest req = HttpRequest.newBuilder(URI.create(url))
                    .header("User-Agent", "stock-analyzer/1.0 (research; contact: local)")
                    .header("Accept", accept)
                    .GET().build();
            HttpResponse<String> res = http.send(req, HttpResponse.BodyHandlers.ofString());
            if (res.statusCode() != 200) {
                throw new ProviderUnavailableException(url + " returned HTTP " + res.statusCode());
            }
            return res.body();
        } catch (IOException | InterruptedException e) {
            if (e instanceof InterruptedException) {
                Thread.currentThread().interrupt();
            }
            throw new ProviderUnavailableException("failed to fetch " + url + ": " + e.getMessage());
        }
    }
}
