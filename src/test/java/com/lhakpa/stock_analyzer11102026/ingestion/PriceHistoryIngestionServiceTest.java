package com.lhakpa.stock_analyzer11102026.ingestion;

import com.lhakpa.stock_analyzer11102026.domain.PriceBar;
import com.lhakpa.stock_analyzer11102026.domain.PriceSeries;
import com.lhakpa.stock_analyzer11102026.domain.Timeframe;
import com.lhakpa.stock_analyzer11102026.ingestion.PriceHistoryIngestionService.Outcome;
import com.lhakpa.stock_analyzer11102026.ingestion.PriceHistoryIngestionService.RunSummary;
import com.lhakpa.stock_analyzer11102026.ingestion.PriceHistoryIngestionService.SymbolResult;
import com.lhakpa.stock_analyzer11102026.provider.MarketDataProvider;
import com.lhakpa.stock_analyzer11102026.provider.ProviderUnavailableException;
import com.lhakpa.stock_analyzer11102026.provider.TickerNotFoundException;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.BiFunction;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class PriceHistoryIngestionServiceTest {

    static final ZoneId NY = ZoneId.of("America/New_York");

    PriceBarStore store;
    TransactionTemplate tx;
    FakeProvider provider;

    @BeforeEach
    void setUp() {
        DriverManagerDataSource ds = new DriverManagerDataSource(
                "jdbc:h2:mem:ingest-" + UUID.randomUUID() + ";DB_CLOSE_DELAY=-1", "sa", "");
        Flyway.configure().dataSource(ds).load().migrate();
        store = new PriceBarStore(new JdbcTemplate(ds));
        tx = new TransactionTemplate(new DataSourceTransactionManager(ds));
        provider = new FakeProvider();
    }

    PriceHistoryIngestionService service(ZonedDateTime now) {
        return new PriceHistoryIngestionService(provider, store, tx, Clock.fixed(now.toInstant(), NY), 3, 10, "iex");
    }

    static ZonedDateTime ny(int y, int m, int d, int h) {
        return ZonedDateTime.of(y, m, d, h, 0, 0, 0, NY);
    }

    static PriceBar bar(String date, double close) {
        return new PriceBar(LocalDate.parse(date), close, close * 1.01, close * 0.99, close, 1_000);
    }

    static PriceSeries series(String symbol, List<PriceBar> bars) {
        return new PriceSeries(symbol, Timeframe.DAILY, bars, null);
    }

    @Test
    void firstRunLoadsThreeYearLookbackAndRecordsCheckpoint() {
        provider.respond("AAA", (from, to) -> series("AAA", List.of(
                bar("2026-11-11", 10), bar("2026-11-12", 11), bar("2026-11-13", 12))));

        SymbolResult r = service(ny(2026, 11, 13, 18)).ingest("aaa");

        assertThat(r.outcome()).isEqualTo(Outcome.FULL_LOAD);
        assertThat(r.inserted()).isEqualTo(3);
        assertThat(provider.calls).containsExactly("AAA 2023-11-13 2026-11-13");
        assertThat(store.load("AAA", LocalDate.MIN, LocalDate.MAX)).hasSize(3);
        PriceBarStore.Checkpoint cp = store.checkpoint("AAA").orElseThrow();
        assertThat(cp.lastBarDate()).isEqualTo(LocalDate.parse("2026-11-13"));
        assertThat(cp.barCount()).isEqualTo(3);
        assertThat(cp.lastError()).isNull();
    }

    @Test
    void rerunWithSameDataIsIdempotentAndFetchesOnlyTheOverlapWindow() {
        provider.respond("AAA", (from, to) -> series("AAA", List.of(
                bar("2026-11-11", 10), bar("2026-11-12", 11), bar("2026-11-13", 12))));
        PriceHistoryIngestionService svc = service(ny(2026, 11, 13, 18));
        svc.ingest("AAA");

        SymbolResult again = svc.ingest("AAA");

        assertThat(again.outcome()).isEqualTo(Outcome.UP_TO_DATE);
        assertThat(again.inserted()).isZero();
        assertThat(provider.calls.get(1)).isEqualTo("AAA 2026-11-03 2026-11-13");
        assertThat(store.load("AAA", LocalDate.MIN, LocalDate.MAX)).hasSize(3);
    }

    @Test
    void nextSessionAppendsOnlyNewBars() {
        List<PriceBar> history = new ArrayList<>(List.of(bar("2026-11-12", 11), bar("2026-11-13", 12)));
        provider.respond("AAA", (from, to) -> series("AAA",
                history.stream().filter(b -> !b.date().isBefore(from) && !b.date().isAfter(to)).toList()));
        service(ny(2026, 11, 13, 18)).ingest("AAA");
        history.add(bar("2026-11-16", 13));

        SymbolResult r = service(ny(2026, 11, 16, 18)).ingest("AAA");

        assertThat(r.outcome()).isEqualTo(Outcome.INCREMENTAL);
        assertThat(r.inserted()).isEqualTo(1);
        assertThat(store.checkpoint("AAA").orElseThrow().lastBarDate()).isEqualTo(LocalDate.parse("2026-11-16"));
        assertThat(store.load("AAA", LocalDate.MIN, LocalDate.MAX)).extracting(PriceBar::close)
                .containsExactly(11.0, 12.0, 13.0);
    }

    @Test
    void changedAdjustmentBasisInOverlapTriggersAtomicFullReload() {
        provider.respond("AAA", (from, to) -> series("AAA", List.of(bar("2026-11-12", 100), bar("2026-11-13", 102))));
        service(ny(2026, 11, 13, 18)).ingest("AAA");
        // 2:1 split on 11-16: the provider now returns history re-adjusted to half the old prices
        provider.respond("AAA", (from, to) -> series("AAA",
                List.of(bar("2026-11-12", 50), bar("2026-11-13", 51), bar("2026-11-16", 52))));

        SymbolResult r = service(ny(2026, 11, 16, 18)).ingest("AAA");

        assertThat(r.outcome()).isEqualTo(Outcome.RELOADED_ADJUSTMENT_CHANGED);
        assertThat(store.load("AAA", LocalDate.MIN, LocalDate.MAX)).extracting(PriceBar::close)
                .containsExactly(50.0, 51.0, 52.0);
        assertThat(provider.calls.get(2)).startsWith("AAA 2023-11-16");
    }

    @Test
    void invalidBarsAreRejectedAndNeverStored() {
        PriceBar broken = new PriceBar(LocalDate.parse("2026-11-12"), 10, 9, 11, 10, 100);
        provider.respond("AAA", (from, to) -> series("AAA", List.of(broken, bar("2026-11-13", 12))));

        SymbolResult r = service(ny(2026, 11, 13, 18)).ingest("AAA");

        assertThat(r.inserted()).isEqualTo(1);
        assertThat(r.rejected()).isEqualTo(1);
        assertThat(store.load("AAA", LocalDate.MIN, LocalDate.MAX)).extracting(PriceBar::date)
                .containsExactly(LocalDate.parse("2026-11-13"));
    }

    @Test
    void duringTheSessionTodaysPartialBarIsNotStored() {
        provider.respond("AAA", (from, to) -> series("AAA", List.of(bar("2026-11-12", 11), bar("2026-11-13", 12))));

        SymbolResult r = service(ny(2026, 11, 13, 11)).ingest("AAA");

        assertThat(provider.calls).containsExactly("AAA 2023-11-12 2026-11-12");
        assertThat(r.inserted()).isEqualTo(1);
        assertThat(store.checkpoint("AAA").orElseThrow().lastBarDate()).isEqualTo(LocalDate.parse("2026-11-12"));
    }

    @Test
    void failuresAreIsolatedPerSymbolAndNeverAdvanceTheCheckpoint() {
        provider.respond("AAA", (from, to) -> series("AAA", List.of(bar("2026-11-13", 12))));
        provider.respond("BAD", (from, to) -> { throw new ProviderUnavailableException("Alpaca 503"); });
        provider.respond("NOPE", (from, to) -> { throw new TickerNotFoundException("NOPE", "Alpaca"); });

        RunSummary summary = service(ny(2026, 11, 13, 18)).ingestAll(List.of("AAA", "BAD", "NOPE"));

        assertThat(summary.succeeded()).isEqualTo(1);
        assertThat(summary.failed()).isEqualTo(2);
        assertThat(summary.barsInserted()).isEqualTo(1);
        PriceBarStore.Checkpoint bad = store.checkpoint("BAD").orElseThrow();
        assertThat(bad.lastBarDate()).isNull();
        assertThat(bad.lastError()).contains("503");
        assertThat(store.checkpoint("NOPE").orElseThrow().lastError()).isNotBlank();
        assertThat(store.checkpoint("AAA").orElseThrow().lastError()).isNull();
    }

    @Test
    void databaseRejectsDuplicateBarsForSameSymbolAndDate() {
        store.insert("AAA", List.of(bar("2026-11-13", 12)), "test", "iex", Instant.EPOCH);

        assertThatThrownBy(() -> store.insert("AAA", List.of(bar("2026-11-13", 13)), "test", "iex", Instant.EPOCH))
                .isInstanceOf(DuplicateKeyException.class);
    }

    static final class FakeProvider implements MarketDataProvider {
        final Map<String, BiFunction<LocalDate, LocalDate, PriceSeries>> responses = new HashMap<>();
        final List<String> calls = new ArrayList<>();

        void respond(String symbol, BiFunction<LocalDate, LocalDate, PriceSeries> f) {
            responses.put(symbol, f);
        }

        @Override
        public PriceSeries dailyBars(String symbol, LocalDate from, LocalDate to) {
            calls.add(symbol + " " + from + " " + to);
            return responses.get(symbol).apply(from, to);
        }

        @Override
        public String name() {
            return "Fake";
        }
    }
}
