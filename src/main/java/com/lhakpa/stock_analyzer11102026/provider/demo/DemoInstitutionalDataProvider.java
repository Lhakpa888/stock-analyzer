package com.lhakpa.stock_analyzer11102026.provider.demo;

import com.lhakpa.stock_analyzer11102026.domain.DataSourceInfo;
import com.lhakpa.stock_analyzer11102026.domain.HoldingsSummary;
import com.lhakpa.stock_analyzer11102026.domain.HoldingsSummary.Change;
import com.lhakpa.stock_analyzer11102026.provider.InstitutionalDataProvider;

import java.time.Clock;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/** Synthetic 13F-style holdings from fictional "Demo" managers. Filing dates fall 30–45 days after quarter end. */
public class DemoInstitutionalDataProvider implements InstitutionalDataProvider {

    private final Clock clock;

    public DemoInstitutionalDataProvider(Clock clock) {
        this.clock = clock;
    }

    @Override
    public Optional<HoldingsSummary> holdings(String ticker) {
        String t = ticker.toUpperCase();
        DemoProfiles.Holdings p = DemoProfiles.HOLDINGS.get(t);
        if (p == null) {
            return Optional.empty();
        }
        LocalDate today = LocalDate.now(clock);
        LocalDate period = DemoFundamentalsProvider.quarterEndOnOrBefore(today);
        while (period.plusDays(45).isAfter(today)) {
            period = DemoFundamentalsProvider.quarterEndOnOrBefore(period.minusDays(1));
        }
        List<HoldingsSummary.Position> positions = new ArrayList<>();
        for (int i = 0; i < p.changes().size(); i++) {
            Change c = p.changes().get(i);
            LocalDate filed = period.plusDays(Math.min(45, 30 + i * 3));
            long shares = c == Change.SOLD_OUT ? 0 : 1_000_000L * (i + 1);
            Double changePct = switch (c) {
                case NEW -> null;
                case INCREASED -> 25.0;
                case REDUCED -> -30.0;
                case UNCHANGED -> 0.0;
                case SOLD_OUT -> -100.0;
            };
            positions.add(new HoldingsSummary.Position("Demo Manager " + (char) ('A' + i), "DEMO" + i, shares, changePct,
                    c == Change.SOLD_OUT ? null : p.weightPct() + i * 0.3, c, filed));
        }
        LocalDate latest = positions.stream().map(HoldingsSummary.Position::filingDate).max(LocalDate::compareTo).orElseThrow();
        return Optional.of(new HoldingsSummary(t, period, latest, positions, new DataSourceInfo(DemoProfiles.SOURCE,
                clock.instant(), latest, true, "Fictional managers; illustrates 13F-style quarter-over-quarter changes")));
    }

    @Override
    public String name() {
        return "Demo (synthetic)";
    }
}
