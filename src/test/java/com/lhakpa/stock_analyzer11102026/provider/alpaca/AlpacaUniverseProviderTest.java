package com.lhakpa.stock_analyzer11102026.provider.alpaca;

import com.lhakpa.stock_analyzer11102026.provider.ProviderUnavailableException;
import com.lhakpa.stock_analyzer11102026.provider.support.ResilientExecutor;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

import java.time.Duration;

import static org.hamcrest.Matchers.startsWith;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.queryParam;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

class AlpacaUniverseProviderTest {

    static final String TRADING = "https://api.example";
    static final String DATA = "https://data.example";

    RestClient.Builder builder;
    MockRestServiceServer server;

    @BeforeEach
    void setUp() {
        builder = RestClient.builder();
        server = MockRestServiceServer.bindTo(builder).build();
    }

    AlpacaUniverseProvider provider(int max, int batchSize, String key) {
        return new AlpacaUniverseProvider(builder.build(), TRADING, DATA, "iex", key, "s",
                new AlpacaUniverseProvider.Selection(20.0, 50.0, max, batchSize),
                new ResilientExecutor("Alpaca", 1, Duration.ZERO, Duration.ZERO, ms -> { }, System::nanoTime));
    }

    static String asset(String symbol, String name, String exchange, boolean tradable, String status) {
        return "{\"symbol\":\"" + symbol + "\",\"name\":\"" + name + "\",\"exchange\":\"" + exchange
                + "\",\"tradable\":" + tradable + ",\"status\":\"" + status + "\"}";
    }

    static String snap(String symbol, double close, long volume) {
        return "\"" + symbol + "\":{\"latestTrade\":{\"p\":" + close + "},"
                + "\"dailyBar\":{\"c\":" + close + ",\"v\":" + volume + "},"
                + "\"prevDailyBar\":{\"c\":" + close + ",\"v\":" + volume + "}}";
    }

    void expectAssets(String... assets) {
        server.expect(requestTo(TRADING + "/v2/assets?status=active&asset_class=us_equity"))
                .andExpect(header("APCA-API-KEY-ID", "k"))
                .andRespond(withSuccess("[" + String.join(",", assets) + "]", MediaType.APPLICATION_JSON));
    }

    @Test
    void keepsOnlyActiveTradableCommonStocksBeforeSnapshots() {
        expectAssets(
                asset("aaa", "Alpha Corp Common Stock", "NYSE", true, "active"),
                asset("DEL", "Delisted Inc", "NYSE", true, "inactive"),
                asset("NOTRD", "Halted Inc", "NYSE", false, "active"),
                asset("OTCX", "Foreign ADR", "OTC", true, "active"),
                asset("ABR.PRD", "Arbor 6.375% Series D Preferred", "NYSE", true, "active"),
                asset("SPACW", "Spac Acquisition Corp Warrant", "NASDAQ", true, "active"),
                asset("SPACU", "Spac Acquisition Corp Units", "NASDAQ", true, "active"),
                asset("SPACR", "Spac Acquisition Corp Rights", "NASDAQ", true, "active"),
                asset("SPY", "SPDR S&P 500 ETF Trust", "NYSE", true, "active"),
                asset("BRK.B", "Berkshire Hathaway Inc. Class B", "NYSE", true, "active"));
        server.expect(requestTo(startsWith(DATA + "/v2/stocks/snapshots?")))
                .andExpect(queryParam("symbols", "AAA,BRK.B"))
                .andExpect(queryParam("feed", "iex"))
                .andRespond(withSuccess("{" + snap("AAA", 30, 1_000_000) + ","
                        + snap("BRK.B", 40, 2_000_000) + "}", MediaType.APPLICATION_JSON));

        assertThat(provider(10, 500, "k").tickers()).containsExactly("BRK.B", "AAA");
        server.verify();
    }

    @Test
    void nameFilterMatchesWholeWordsSoRealCompaniesAreKept() {
        expectAssets(
                asset("NFLX", "Netflix, Inc. Common Stock", "NASDAQ", true, "active"),
                asset("UNH", "UnitedHealth Group Incorporated Common Stock", "NYSE", true, "active"),
                asset("UPS", "United Parcel Service, Inc. Class B Common Stock", "NYSE", true, "active"),
                asset("UAL", "United Airlines Holdings, Inc. Common Stock", "NASDAQ", true, "active"),
                asset("CYH", "Community Health Systems, Inc. Common Stock", "NYSE", true, "active"),
                asset("BHF", "Brighthouse Financial, Inc. Common Stock", "NASDAQ", true, "active"),
                asset("SPACW", "Spac Acquisition Corp - Warrants", "NASDAQ", true, "active"),
                asset("SPACV", "Spac Acquisition Corp Warrant", "NASDAQ", true, "active"),
                asset("SPACU", "Spac Acquisition Corp - Unit", "NASDAQ", true, "active"),
                asset("SPACR", "Spac Acquisition Corp - Right", "NASDAQ", true, "active"),
                asset("ABRP", "Arbor Realty 6.25% Series E Preferred Stock", "NYSE", true, "active"),
                asset("NOTEZ", "Big Corp 5.25% Senior Notes due 2030", "NYSE", true, "active"),
                asset("IWM", "iShares Russell 2000 ETF", "NYSE", true, "active"),
                asset("TSM", "Taiwan Semiconductor Manufacturing Company Ltd. American Depositary Shares",
                        "NYSE", true, "active"));
        server.expect(requestTo(startsWith(DATA + "/v2/stocks/snapshots?")))
                .andExpect(queryParam("symbols", "BHF,CYH,NFLX,UAL,UNH,UPS"))
                .andRespond(withSuccess("{" + snap("BHF", 30, 1_000) + "," + snap("CYH", 30, 2_000) + ","
                        + snap("NFLX", 30, 3_000) + "," + snap("UAL", 30, 4_000) + ","
                        + snap("UNH", 30, 5_000) + "," + snap("UPS", 30, 6_000) + "}",
                        MediaType.APPLICATION_JSON));

        assertThat(provider(10, 500, "k").tickers())
                .containsExactly("UPS", "UNH", "UAL", "NFLX", "CYH", "BHF");
        server.verify();
    }

    @Test
    void keepsPriceRangeRanksByDollarVolumeAndCaps() {
        expectAssets(
                asset("LOW", "Low Price Inc", "NYSE", true, "active"),
                asset("HIGH", "High Price Inc", "NYSE", true, "active"),
                asset("MID", "Mid Price Inc", "NYSE", true, "active"),
                asset("TOP", "Top Liquid Inc", "NYSE", true, "active"),
                asset("THIN", "Thin Traded Inc", "NYSE", true, "active"));
        server.expect(requestTo(startsWith(DATA + "/v2/stocks/snapshots?")))
                .andRespond(withSuccess("{"
                        + snap("LOW", 5, 90_000_000) + ","
                        + snap("HIGH", 400, 90_000_000) + ","
                        + snap("MID", 25, 2_000_000) + ","
                        + snap("TOP", 40, 3_000_000) + ","
                        + snap("THIN", 30, 10_000) + "}", MediaType.APPLICATION_JSON));

        assertThat(provider(2, 500, "k").tickers()).containsExactly("TOP", "MID");
        server.verify();
    }

    @Test
    void requestsSnapshotsInBatchesAndSkipsMissingBars() {
        expectAssets(
                asset("AAA", "A Corp", "NYSE", true, "active"),
                asset("BBB", "B Corp", "NYSE", true, "active"),
                asset("CCC", "C Corp", "NYSE", true, "active"));
        server.expect(requestTo(startsWith(DATA + "/v2/stocks/snapshots?")))
                .andExpect(queryParam("symbols", "AAA,BBB"))
                .andRespond(withSuccess("{" + snap("AAA", 30, 1_000)
                        + ",\"BBB\":{\"latestTrade\":null,\"dailyBar\":null,\"prevDailyBar\":null}}",
                        MediaType.APPLICATION_JSON));
        server.expect(requestTo(startsWith(DATA + "/v2/stocks/snapshots?")))
                .andExpect(queryParam("symbols", "CCC"))
                .andRespond(withSuccess("{" + snap("CCC", 35, 5_000) + "}", MediaType.APPLICATION_JSON));

        assertThat(provider(10, 2, "k").tickers()).containsExactly("CCC", "AAA");
        server.verify();
    }

    @Test
    void usesPreviousSessionWhenItIsMoreLiquidThanAPartialSession() {
        expectAssets(
                asset("EARLY", "Early Corp", "NYSE", true, "active"),
                asset("STEADY", "Steady Corp", "NYSE", true, "active"));
        server.expect(requestTo(startsWith(DATA + "/v2/stocks/snapshots?")))
                .andRespond(withSuccess("{"
                        + "\"EARLY\":{\"dailyBar\":{\"c\":30,\"v\":100},"
                        + "\"prevDailyBar\":{\"c\":29,\"v\":9000000}},"
                        + "\"STEADY\":{\"dailyBar\":{\"c\":30,\"v\":1000000},"
                        + "\"prevDailyBar\":{\"c\":30,\"v\":1000000}}}", MediaType.APPLICATION_JSON));

        assertThat(provider(10, 500, "k").tickers()).containsExactly("EARLY", "STEADY");
        server.verify();
    }

    @Test
    void missingCredentialsFailFast() {
        assertThatThrownBy(() -> provider(10, 500, "").tickers())
                .isInstanceOf(ProviderUnavailableException.class).hasMessageContaining("ALPACA_API_KEY");
    }

    @Test
    void emptyAssetListIsProviderFailureNotEmptyUniverse() {
        expectAssets();
        assertThatThrownBy(() -> provider(10, 500, "k").tickers())
                .isInstanceOf(ProviderUnavailableException.class);
        server.verify();
    }

    @Test
    void snapshotOutageIsProviderFailureNotAlphabeticalFallback() {
        expectAssets(asset("AAA", "Alpha Corp", "NYSE", true, "active"));
        server.expect(requestTo(startsWith(DATA + "/v2/stocks/snapshots?")))
                .andRespond(withStatus(HttpStatus.INTERNAL_SERVER_ERROR));
        assertThatThrownBy(() -> provider(10, 500, "k").tickers())
                .isInstanceOf(ProviderUnavailableException.class);
        server.verify();
    }

    @Test
    void noSymbolInPriceRangeExplainsTheUniverseIsEmpty() {
        expectAssets(asset("LOW", "Low Price Inc", "NYSE", true, "active"));
        server.expect(requestTo(startsWith(DATA + "/v2/stocks/snapshots?")))
                .andRespond(withSuccess("{" + snap("LOW", 5, 1_000) + "}", MediaType.APPLICATION_JSON));
        assertThatThrownBy(() -> provider(10, 500, "k").tickers())
                .isInstanceOf(ProviderUnavailableException.class)
                .hasMessageContaining("20.00").hasMessageContaining("50.00");
        server.verify();
    }

    @Test
    void nullPriceBoundsRankAllPricesByDollarVolume() {
        expectAssets(
                asset("LOW", "Low Price Inc", "NYSE", true, "active"),
                asset("HIGH", "High Price Inc", "NYSE", true, "active"),
                asset("MID", "Mid Price Inc", "NYSE", true, "active"));
        server.expect(requestTo(startsWith(DATA + "/v2/stocks/snapshots?")))
                .andRespond(withSuccess("{" + snap("LOW", 5, 1_000_000) + "," + snap("HIGH", 400, 1_000_000) + ","
                        + snap("MID", 25, 1_000_000) + "}", MediaType.APPLICATION_JSON));
        AlpacaUniverseProvider unbounded = new AlpacaUniverseProvider(builder.build(), TRADING, DATA, "iex", "k", "s",
                new AlpacaUniverseProvider.Selection(null, null, 10, 500),
                new ResilientExecutor("Alpaca", 1, Duration.ZERO, Duration.ZERO, ms -> { }, System::nanoTime));

        assertThat(unbounded.tickers()).containsExactly("HIGH", "MID", "LOW");
        server.verify();
    }

    @Test
    void zeroMaxReturnsFullRankedUniverseInsteadOfCapping() {
        expectAssets(
                asset("AAA", "A Corp", "NYSE", true, "active"),
                asset("BBB", "B Corp", "NYSE", true, "active"),
                asset("CCC", "C Corp", "NYSE", true, "active"),
                asset("DDD", "D Corp", "NYSE", true, "active"));
        server.expect(requestTo(startsWith(DATA + "/v2/stocks/snapshots?")))
                .andRespond(withSuccess("{"
                        + snap("AAA", 30, 1_000) + "," + snap("BBB", 30, 4_000) + ","
                        + snap("CCC", 30, 3_000) + "," + snap("DDD", 30, 2_000) + "}",
                        MediaType.APPLICATION_JSON));

        assertThat(provider(0, 500, "k").tickers()).containsExactly("BBB", "CCC", "DDD", "AAA");
        server.verify();
    }

    @Test
    void providerNameMentionsSnapshots() {
        assertThat(provider(10, 500, "k").name()).containsIgnoringCase("snapshot");
    }
}
