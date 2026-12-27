package com.lhakpa.stock_analyzer11102026.application.scoreboard;

import com.lhakpa.stock_analyzer11102026.application.PickReportStore;
import com.lhakpa.stock_analyzer11102026.domain.PriceBar;
import com.lhakpa.stock_analyzer11102026.ingestion.PriceBarStore;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/** Only COMPLETED LIVE scans count; DEMO data and failed or running scans are never mixed in. */
class ScoreboardStoreTest {

    final JdbcTemplate jdbc = h2();

    static JdbcTemplate h2() {
        DriverManagerDataSource ds = new DriverManagerDataSource(
                "jdbc:h2:mem:board-" + UUID.randomUUID() + ";MODE=PostgreSQL;DB_CLOSE_DELAY=-1", "sa", "");
        Flyway.configure().dataSource(ds).load().migrate();
        return new JdbcTemplate(ds);
    }

    void run(long id, String status, String mode) {
        jdbc.update("INSERT INTO scan_run (id, status, trigger_source, data_mode, started_at) "
                + "VALUES (?, ?, 'SCHEDULED', ?, CURRENT_TIMESTAMP)", id, status, mode);
    }

    void candidate(long run, String ticker, String state, LocalDate asOf) {
        jdbc.update("INSERT INTO scan_candidate (scan_run_id, ticker, state, rank, can_slim_score, technical_score, "
                + "institutional_score, completeness_pct, regime, last_price, as_of_date, created_at) "
                + "VALUES (?, ?, ?, 1, 70, 60, 0, 80, 'FAVORABLE', 999.0, ?, CURRENT_TIMESTAMP)",
                run, ticker, state, asOf);
    }

    @Test
    void onlyCompletedLiveScansAreScoredAndSavedReportsAreFlagged() {
        LocalDate d = LocalDate.of(2026, 1, 2);
        run(1, "COMPLETED", "LIVE");
        run(2, "COMPLETED", "DEMO");
        run(3, "FAILED", "LIVE");
        run(4, "RUNNING", "LIVE");
        candidate(1, "AAA", "WATCHLIST", d);
        candidate(1, "BAD", "INVALIDATED", d);
        candidate(2, "DEMO", "WATCHLIST", d);
        candidate(3, "FAIL", "WATCHLIST", d);
        candidate(4, "RUN", "WATCHLIST", d);
        new PickReportStore(jdbc).save(1, "AAA", "{}", Instant.parse("2026-01-02T21:00:00Z"));

        List<PickScoreboard.Pick> picks = new ScoreboardStore(jdbc).picks();

        assertThat(picks).extracting(PickScoreboard.Pick::ticker).containsExactly("AAA", "BAD");
        assertThat(picks.get(0).hasReport()).isTrue();
        assertThat(picks.get(1).hasReport()).isFalse();
    }

    @Test
    void recentTickersCoverTheLast90DaysOfLiveRadar() {
        run(1, "COMPLETED", "LIVE");
        run(2, "COMPLETED", "DEMO");
        candidate(1, "OLD", "WATCHLIST", LocalDate.of(2026, 8, 1));
        candidate(1, "NEW", "WATCHLIST", LocalDate.of(2026, 12, 1));
        candidate(1, "THIN", "INSUFFICIENT_DATA", LocalDate.of(2026, 12, 1));
        candidate(2, "DEMO", "WATCHLIST", LocalDate.of(2026, 12, 1));
        Clock clock = Clock.fixed(Instant.parse("2026-12-27T12:00:00Z"), ZoneOffset.UTC);

        ScoreboardService service = new ScoreboardService(new ScoreboardStore(jdbc), new PriceBarStore(jdbc), "SPY",
                clock);

        assertThat(service.recentTickers()).containsExactly("NEW", "THIN");
    }

    @Test
    void anEmptyDatabaseGivesAnEmptyScoreboard() {
        PickScoreboard.Report r = new ScoreboardService(new ScoreboardStore(jdbc), new PriceBarStore(jdbc), "SPY",
                Clock.systemUTC()).scoreboard();

        assertThat(r.picks()).isEmpty();
        assertThat(r.allPicks()).allSatisfy(s -> assertThat(s.scored()).isZero());
        assertThat(r.dataThrough()).isNull();
    }

    @Test
    void scoresFromStoredBarsNotFromTheSavedLastPrice() {
        run(1, "COMPLETED", "LIVE");
        candidate(1, "AAA", "WATCHLIST", LocalDate.of(2026, 1, 2)); // saved last_price 999
        PriceBarStore bars = new PriceBarStore(jdbc);
        List<PriceBar> spy = new java.util.ArrayList<>();
        List<PriceBar> aaa = new java.util.ArrayList<>();
        for (int i = 1; i <= 5; i++) {
            LocalDate day = PickScoreboardTest.session(i);
            spy.add(PickScoreboardTest.bar(day, 100, 100));
            aaa.add(PickScoreboardTest.bar(day, 20, i == 5 ? 22 : 20));
        }
        bars.insert("SPY", spy, "test", "iex", Instant.now());
        bars.insert("AAA", aaa, "test", "iex", Instant.now());

        PickScoreboard.Report r = new ScoreboardService(new ScoreboardStore(jdbc), bars, "SPY", Clock.systemUTC())
                .scoreboard();

        PickScoreboard.Outcome five = r.picks().get(0).outcomes().get(0);
        assertThat(five.entryPrice()).isEqualTo(20.0);
        assertThat(five.returnPct()).isEqualTo(10.0, org.assertj.core.api.Assertions.within(1e-9));
        assertThat(five.benchmarkReturnPct()).isZero();
    }
}
