package com.lhakpa.stock_analyzer11102026.provider.alpaca;

import com.lhakpa.stock_analyzer11102026.provider.ProviderUnavailableException;
import com.lhakpa.stock_analyzer11102026.provider.UniverseProvider;
import com.lhakpa.stock_analyzer11102026.provider.support.HttpErrors;
import com.lhakpa.stock_analyzer11102026.provider.support.ResilientExecutor;
import org.springframework.web.client.RestClient;
import org.springframework.web.util.UriComponentsBuilder;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.regex.Pattern;

/**
 * Live universe: {@code GET /v2/assets} narrowed to active, tradable common stocks, then
 * {@code GET /v2/stocks/snapshots} in batches to keep only names inside the configured price
 * band, ranked by session dollar volume and capped. No alphabetical slice, no silent fallback.
 */
public class AlpacaUniverseProvider implements UniverseProvider {

    /** Price band (null bound = unbounded), universe cap and snapshot batch size, from scan configuration. */
    public record Selection(Double minPrice, Double maxPrice, int max, int batchSize) {
        boolean inRange(double price) {
            return (minPrice == null || price >= minPrice) && (maxPrice == null || price <= maxPrice);
        }

        String describe() {
            return String.format(java.util.Locale.ROOT, "%s-%s",
                    minPrice == null ? "any" : String.format(java.util.Locale.ROOT, "%.2f", minPrice),
                    maxPrice == null ? "any" : String.format(java.util.Locale.ROOT, "%.2f", maxPrice));
        }
    }

    private static final String NAME = "Alpaca assets + snapshots";
    private static final Pattern COMMON_TICKER = Pattern.compile("^[A-Z]{1,5}([.-][A-Z]{1,2})?$");
    private static final Pattern NON_COMMON_NAME = Pattern.compile(
            "\\b(WARRANTS?|UNITS?|RIGHTS?|PREFERRED|DEPOSIT[A-Z]*|ETFS?|ETNS?|FUNDS?|TRUST|NOTES?|BONDS?)\\b",
            Pattern.CASE_INSENSITIVE);

    private final RestClient client;
    private final String tradingBaseUrl;
    private final String dataBaseUrl;
    private final String feed;
    private final String keyId;
    private final String secret;
    private final Selection selection;
    private final ResilientExecutor executor;
    private final JsonMapper mapper = JsonMapper.builder().build();

    public AlpacaUniverseProvider(RestClient client, String tradingBaseUrl, String dataBaseUrl, String feed,
                                  String keyId, String secret, Selection selection, ResilientExecutor executor) {
        this.client = client;
        this.tradingBaseUrl = tradingBaseUrl;
        this.dataBaseUrl = dataBaseUrl;
        this.feed = feed;
        this.keyId = keyId;
        this.secret = secret;
        this.selection = selection;
        this.executor = executor;
    }

    @Override
    public List<String> tickers() {
        if (keyId == null || keyId.isBlank() || secret == null || secret.isBlank()) {
            throw new ProviderUnavailableException(
                    "Alpaca credentials missing; set ALPACA_API_KEY and ALPACA_API_SECRET");
        }
        List<String> symbols = commonStockSymbols(fetchAssets());
        if (symbols.isEmpty()) {
            throw new ProviderUnavailableException("Alpaca assets endpoint returned no usable common stocks");
        }

        List<Ranked> ranked = new ArrayList<>();
        for (List<String> batch : batches(symbols, Math.max(1, selection.batchSize()))) {
            JsonNode snaps = mapper.readTree(fetchSnapshots(batch));
            for (String symbol : snaps.propertyNames()) {
                JsonNode snap = snaps.get(symbol);
                Double price = price(snap);
                if (price == null || !selection.inRange(price)) {
                    continue;
                }
                ranked.add(new Ranked(symbol, liquidity(price, snap)));
            }
        }
        if (ranked.isEmpty()) {
            throw new ProviderUnavailableException("No Alpaca symbols inside configured price range "
                    + selection.describe() + " after snapshot filtering");
        }
        java.util.stream.Stream<Ranked> sorted = ranked.stream()
                .sorted(Comparator.comparingDouble(Ranked::dollarVolume).reversed()
                        .thenComparing(Ranked::symbol));
        return (selection.max() > 0 ? sorted.limit(selection.max()) : sorted)
                .map(Ranked::symbol)
                .toList();
    }

    private String fetchAssets() {
        String url = tradingBaseUrl + "/v2/assets?status=active&asset_class=us_equity";
        return executor.call(() -> HttpErrors.translate("Alpaca assets", "*", () -> client.get().uri(url)
                .header("APCA-API-KEY-ID", keyId)
                .header("APCA-API-SECRET-KEY", secret)
                .retrieve().body(String.class)));
    }

    private String fetchSnapshots(List<String> batch) {
        String url = UriComponentsBuilder.fromUriString(dataBaseUrl)
                .path("/v2/stocks/snapshots")
                .queryParam("symbols", String.join(",", batch))
                .queryParam("feed", feed)
                .build().toUriString();
        return executor.call(() -> HttpErrors.translate(NAME, String.join(",", batch),
                () -> client.get().uri(url)
                        .header("APCA-API-KEY-ID", keyId)
                        .header("APCA-API-SECRET-KEY", secret)
                        .retrieve().body(String.class)));
    }

    private List<String> commonStockSymbols(String assetsJson) {
        JsonNode root = mapper.readTree(assetsJson);
        List<String> out = new ArrayList<>();
        for (JsonNode a : root) {
            String symbol = a.path("symbol").asString("").toUpperCase();
            String exchange = a.path("exchange").asString("");
            String name = a.path("name").asString("");
            if (!a.path("tradable").asBoolean(false) || !"active".equals(a.path("status").asString(""))) {
                continue;
            }
            if (!COMMON_TICKER.matcher(symbol).matches() || "OTC".equalsIgnoreCase(exchange)
                    || NON_COMMON_NAME.matcher(name).find()) {
                continue;
            }
            out.add(symbol);
        }
        return out.stream().distinct().sorted().toList();
    }

    /** Latest usable price: today's daily bar close, else previous session close, else latest trade. */
    private Double price(JsonNode snap) {
        double daily = snap.path("dailyBar").path("c").asDouble(0);
        if (daily > 0) {
            return daily;
        }
        double prev = snap.path("prevDailyBar").path("c").asDouble(0);
        if (prev > 0) {
            return prev;
        }
        double trade = snap.path("latestTrade").path("p").asDouble(0);
        return trade > 0 ? trade : null;
    }

    /** Session dollar volume; a partial early-session bar never outranks a full prior session. */
    private double liquidity(double price, JsonNode snap) {
        long daily = snap.path("dailyBar").path("v").asLong(0);
        long prev = snap.path("prevDailyBar").path("v").asLong(0);
        return price * Math.max(daily, prev);
    }

    private static List<List<String>> batches(List<String> symbols, int size) {
        List<List<String>> out = new ArrayList<>();
        for (int i = 0; i < symbols.size(); i += size) {
            out.add(symbols.subList(i, Math.min(i + size, symbols.size())));
        }
        return out;
    }

    private record Ranked(String symbol, double dollarVolume) { }

    @Override
    public String name() {
        return NAME;
    }
}
