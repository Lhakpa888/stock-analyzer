package com.lhakpa.stock_analyzer11102026.thirteenf;

import com.lhakpa.stock_analyzer11102026.domain.DataSourceInfo;
import com.lhakpa.stock_analyzer11102026.domain.HoldingsSummary;
import com.lhakpa.stock_analyzer11102026.provider.InstitutionalDataProvider;
import com.lhakpa.stock_analyzer11102026.thirteenf.HoldingsCalculator.Period;
import com.lhakpa.stock_analyzer11102026.thirteenf.HoldingsCalculator.PositionChange;

import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.NavigableMap;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Tracked-manager holdings from stored SEC 13F filings. For every active manager that has been
 * loaded, the latest quarter is compared with the previous one. Per-manager views are cached
 * (a Radar scan asks for hundreds of tickers) and cleared via {@link #invalidate()} after loads.
 *
 * <p>Empty {@code Optional} = no manager loaded yet (data missing). A summary with no positions
 * = data loaded, and no tracked manager reports holding the stock.</p>
 */
public class SecThirteenFProvider implements InstitutionalDataProvider {

    public static final String NAME = "SEC EDGAR Form 13F (tracked managers)";

    private record ManagerView(String cik, String name, LocalDate period, LocalDate latestFiling,
                               Map<String, PositionChange> changes) { }

    private final ThirteenFStore store;
    private final Map<String, Optional<ManagerView>> cache = new ConcurrentHashMap<>();

    public SecThirteenFProvider(ThirteenFStore store) {
        this.store = store;
    }

    public void invalidate() {
        cache.clear();
    }

    @Override
    public Optional<HoldingsSummary> holdings(String rawTicker) {
        String ticker = rawTicker.trim().toUpperCase(Locale.ROOT);
        List<ManagerView> views = new ArrayList<>();
        for (ThirteenFStore.Manager m : store.managers()) {
            if (m.active() && m.lastLoadedAt() != null) {
                cache.computeIfAbsent(m.cik(), k -> view(m)).ifPresent(views::add);
            }
        }
        if (views.isEmpty()) {
            return Optional.empty();
        }
        List<String> cusips = store.cusipsForTicker(ticker);
        List<HoldingsSummary.Position> positions = new ArrayList<>();
        for (ManagerView v : views) {
            cusips.stream().map(v.changes()::get).filter(java.util.Objects::nonNull).findFirst()
                    .ifPresent(c -> positions.add(new HoldingsSummary.Position(v.name(), v.cik(), c.shares(),
                            c.sharesChangePct(), c.weightPct(), c.change(), c.filingDate())));
        }
        LocalDate period = views.stream().map(ManagerView::period).max(LocalDate::compareTo).orElseThrow();
        LocalDate latest = positions.isEmpty()
                ? views.stream().map(ManagerView::latestFiling).max(LocalDate::compareTo).orElseThrow()
                : positions.stream().map(HoldingsSummary.Position::filingDate).max(LocalDate::compareTo).orElseThrow();
        String notes = views.size() + " tracked manager(s) loaded; changes compare reported quarter-end holdings, "
                + "not trades";
        return Optional.of(new HoldingsSummary(ticker, period, latest, positions,
                new DataSourceInfo(NAME, Instant.now(), latest, false, notes)));
    }

    private Optional<ManagerView> view(ThirteenFStore.Manager m) {
        NavigableMap<LocalDate, Period> periods = HoldingsCalculator.effectivePeriods(store.filings(m.cik()));
        if (periods.isEmpty()) {
            return Optional.empty();
        }
        LocalDate latest = periods.lastKey();
        return Optional.of(new ManagerView(m.cik(), m.name(), latest, periods.get(latest).latestFilingDate(),
                HoldingsCalculator.changes(periods, latest)));
    }

    /** Manager row for the Managers tab; period/filing null when nothing is loaded yet. */
    public record ManagerSnapshot(String cik, String name, boolean active, Instant lastLoadedAt, String lastError,
                                  LocalDate latestPeriod, LocalDate latestFiling, int holdings) { }

    /** One position of a manager's latest quarter; {@code ticker} null when the CUSIP is unmapped. */
    public record HoldingRow(String cusip, String ticker, String issuer, long shares, long valueUsd, Double weightPct,
                             HoldingsSummary.Change change, Double sharesChangePct) { }

    public List<ManagerSnapshot> managers() {
        List<ManagerSnapshot> out = new ArrayList<>();
        for (ThirteenFStore.Manager m : store.managers()) {
            Optional<ManagerView> v = m.lastLoadedAt() == null ? Optional.empty()
                    : cache.computeIfAbsent(m.cik(), k -> view(m));
            out.add(new ManagerSnapshot(m.cik(), m.name(), m.active(), m.lastLoadedAt(), m.lastError(),
                    v.map(ManagerView::period).orElse(null), v.map(ManagerView::latestFiling).orElse(null),
                    v.map(x -> (int) x.changes().values().stream()
                            .filter(c -> c.change() != HoldingsSummary.Change.SOLD_OUT).count()).orElse(0)));
        }
        return out;
    }

    /** Latest-quarter positions, largest weight first, sold-out positions last; empty if unknown/unloaded. */
    public List<HoldingRow> managerHoldings(String cik) {
        Optional<ThirteenFStore.Manager> m = store.manager(cik);
        if (m.isEmpty() || m.get().lastLoadedAt() == null) {
            return List.of();
        }
        Optional<ManagerView> v = cache.computeIfAbsent(cik, k -> view(m.get()));
        if (v.isEmpty()) {
            return List.of();
        }
        Map<String, String> tickers = store.tickers(v.get().changes().keySet());
        return v.get().changes().values().stream()
                .map(c -> new HoldingRow(c.cusip(), tickers.get(c.cusip()), c.issuer(), c.shares(), c.valueUsd(),
                        c.weightPct(), c.change(), c.sharesChangePct()))
                .sorted(java.util.Comparator
                        .comparing((HoldingRow r) -> r.change() == HoldingsSummary.Change.SOLD_OUT)
                        .thenComparing(r -> -r.valueUsd()))
                .toList();
    }

    @Override
    public String name() {
        return NAME;
    }
}
