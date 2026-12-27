package com.lhakpa.stock_analyzer11102026.thirteenf;

import com.lhakpa.stock_analyzer11102026.domain.HoldingsSummary.Change;
import com.lhakpa.stock_analyzer11102026.thirteenf.ThirteenFParser.Holding;

import java.time.LocalDate;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.NavigableMap;
import java.util.Set;
import java.util.TreeMap;

/**
 * Turns one manager's stored 13F filings into effective holdings per quarter and
 * quarter-over-quarter changes. Pure functions — no I/O.
 *
 * <p>Per period, filings are applied in filed-date order: an original or a {@code RESTATEMENT}
 * amendment replaces everything before it; a {@code NEW HOLDINGS} amendment adds rows. Each
 * position remembers the filed date of the filing that last supplied it, so it is not visible
 * to analysis before that date.</p>
 */
public final class HoldingsCalculator {

    private HoldingsCalculator() { }

    public record StoredFiling(String accession, LocalDate periodOfReport, LocalDate filingDate,
                               String amendmentType, List<Holding> holdings) { }

    public record Position(String cusip, String issuer, long shares, long valueUsd, LocalDate filingDate) { }

    public record Period(LocalDate periodOfReport, Map<String, Position> positions, long totalValueUsd,
                         LocalDate latestFilingDate) { }

    /** Change of one CUSIP between the given period and the one before it. */
    public record PositionChange(String cusip, String issuer, long shares, long valueUsd, Double weightPct,
                                 Change change, Double sharesChangePct, LocalDate filingDate) { }

    public static NavigableMap<LocalDate, Period> effectivePeriods(List<StoredFiling> filings) {
        Map<LocalDate, List<StoredFiling>> byPeriod = new HashMap<>();
        filings.forEach(f -> byPeriod.computeIfAbsent(f.periodOfReport(), k -> new java.util.ArrayList<>()).add(f));
        NavigableMap<LocalDate, Period> out = new TreeMap<>();
        byPeriod.forEach((period, list) -> {
            List<StoredFiling> ordered = list.stream()
                    .sorted(Comparator.comparing(StoredFiling::filingDate).thenComparing(StoredFiling::accession))
                    .toList();
            Map<String, Position> positions = new LinkedHashMap<>();
            LocalDate latest = null;
            for (StoredFiling f : ordered) {
                if (!ThirteenFParser.NEW_HOLDINGS.equals(f.amendmentType())) {
                    positions.clear(); // original filing or restatement: replaces earlier rows
                }
                for (Holding h : f.holdings()) {
                    positions.put(h.cusip(), new Position(h.cusip(), h.issuer(), h.shares(), h.valueUsd(),
                            f.filingDate()));
                }
                latest = f.filingDate();
            }
            long total = positions.values().stream().mapToLong(Position::valueUsd).sum();
            out.put(period, new Period(period, Map.copyOf(positions), total, latest));
        });
        return out;
    }

    /**
     * Changes for {@code period} versus the previous loaded period. A CUSIP held before but not
     * now is SOLD_OUT (dated by the current period's latest filing). With no earlier period
     * loaded, positions are UNCHANGED with an unknown change percentage — never claimed as NEW.
     */
    public static Map<String, PositionChange> changes(NavigableMap<LocalDate, Period> periods, LocalDate period) {
        Period cur = periods.get(period);
        if (cur == null) {
            return Map.of();
        }
        Map.Entry<LocalDate, Period> prevEntry = periods.lowerEntry(period);
        Map<String, Position> prev = prevEntry == null ? null : prevEntry.getValue().positions();
        Set<String> cusips = new LinkedHashSet<>(cur.positions().keySet());
        if (prev != null) {
            cusips.addAll(prev.keySet());
        }
        Map<String, PositionChange> out = new LinkedHashMap<>();
        for (String cusip : cusips) {
            Position now = cur.positions().get(cusip);
            Position before = prev == null ? null : prev.get(cusip);
            if (now == null) {
                out.put(cusip, new PositionChange(cusip, before.issuer(), 0, 0, 0.0, Change.SOLD_OUT, -100.0,
                        cur.latestFilingDate()));
                continue;
            }
            Change change;
            Double pct = null;
            if (prev == null) {
                change = Change.UNCHANGED;
            } else if (before == null) {
                change = Change.NEW;
            } else {
                pct = before.shares() == 0 ? null : round2((now.shares() - before.shares()) * 100.0 / before.shares());
                change = now.shares() > before.shares() ? Change.INCREASED
                        : now.shares() < before.shares() ? Change.REDUCED : Change.UNCHANGED;
            }
            Double weight = cur.totalValueUsd() <= 0 ? null : round2(now.valueUsd() * 100.0 / cur.totalValueUsd());
            out.put(cusip, new PositionChange(cusip, now.issuer(), now.shares(), now.valueUsd(), weight, change, pct,
                    now.filingDate()));
        }
        return out;
    }

    private static double round2(double v) {
        return Math.round(v * 100.0) / 100.0;
    }
}
