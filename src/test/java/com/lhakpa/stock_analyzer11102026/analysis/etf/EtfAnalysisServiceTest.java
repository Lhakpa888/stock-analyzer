package com.lhakpa.stock_analyzer11102026.analysis.etf;

import com.lhakpa.stock_analyzer11102026.domain.PriceBar;
import com.lhakpa.stock_analyzer11102026.ingestion.PriceBarStore;
import com.lhakpa.stock_analyzer11102026.universe.SymbolMaster;
import com.lhakpa.stock_analyzer11102026.universe.SymbolMasterStore;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;

import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest
@ActiveProfiles("test")
class EtfAnalysisServiceTest {

    @Autowired JdbcTemplate jdbc;
    PriceBarStore bars;
    SymbolMasterStore master;
    EtfAnalysisService svc;

    @BeforeEach
    void setUp() {
        jdbc.update("DELETE FROM price_bar");
        jdbc.update("DELETE FROM symbol_master");
        bars = new PriceBarStore(jdbc);
        master = new SymbolMasterStore(jdbc);
        svc = new EtfAnalysisService(bars, master, java.time.Clock.systemUTC(), "SPY");
    }

    private void seed(String sym, double start, double end, int n, long vol) {
        List<PriceBar> out = new ArrayList<>();
        LocalDate d = LocalDate.of(2025, 1, 1);
        for (int i = 0; i < n; i++) {
            double c = start + (end - start) * i / n;
            out.add(new PriceBar(d.plusDays(i), c - 0.5, c + 1, c - 1, c, vol));
        }
        jdbc.batchUpdate("INSERT INTO price_bar (symbol, trade_date, open_price, high_price, low_price, "
                + "close_price, volume, adjustment, provider, feed, ingested_at) "
                + "VALUES (?,?,?,?,?,?,?,?,?,?,?)", out, 500, (ps, b) -> {
            ps.setString(1, sym); ps.setDate(2, java.sql.Date.valueOf(b.date()));
            ps.setDouble(3, b.open()); ps.setDouble(4, b.high()); ps.setDouble(5, b.low());
            ps.setDouble(6, b.close()); ps.setLong(7, b.volume()); ps.setString(8, "all");
            ps.setString(9, "test"); ps.setString(10, "test");
            ps.setTimestamp(11, java.sql.Timestamp.from(java.time.Instant.EPOCH));
        });
    }

    @Test
    void etfGetsFundMetricsNotCompanyScores() {
        master.upsertAll(List.of(new SymbolMaster("QQQ", "Invesco QQQ Trust",
                SymbolMaster.AssetType.ETF, "Q", "G", true, "test", Instant.EPOCH)));
        seed("QQQ", 400, 500, 300, 40_000_000);
        seed("SPY", 450, 480, 300, 60_000_000);

        var r = svc.analyze("QQQ").orElseThrow();
        assertThat(r.assetType()).isEqualTo("ETF");
        assertThat(r.fundName()).isEqualTo("Invesco QQQ Trust");
        assertThat(r.trend()).isEqualTo("UP");
        assertThat(r.classification()).isEqualTo("TREND_FAVORABLE");
        assertThat(r.relStrengthVsBenchmark3M()).isNotNull();
        assertThat(r.unavailableMetadata()).contains("expense ratio", "fund AUM");
        assertThat(r.toString()).doesNotContain("canSlim", "debt", "eps");
    }

    @Test
    void leveragedAndInverseFlagsFromFundName() {
        master.upsertAll(List.of(new SymbolMaster("TQQQ", "ProShares UltraPro QQQ 3X",
                SymbolMaster.AssetType.ETF, "Q", "G", true, "test", Instant.EPOCH)));
        seed("TQQQ", 40, 60, 300, 80_000_000);
        seed("SPY", 450, 480, 300, 60_000_000);

        var r = svc.analyze("TQQQ").orElseThrow();
        assertThat(r.leveragedSuspect()).isTrue();
        assertThat(r.warnings().toString()).containsIgnoringCase("leveraged");
    }

    @Test
    void insufficientBarsReturnsEmpty() {
        master.upsertAll(List.of(new SymbolMaster("NEW", "New ETF",
                SymbolMaster.AssetType.ETF, "Q", "G", true, "test", Instant.EPOCH)));
        seed("NEW", 20, 21, 30, 500_000);
        assertThat(svc.analyze("NEW")).isEmpty();
    }
}
