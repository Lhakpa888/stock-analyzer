package com.lhakpa.stock_analyzer11102026.thirteenf;

import com.lhakpa.stock_analyzer11102026.thirteenf.ThirteenFParser.FilingRef;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DuplicateKeyException;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/**
 * Loads tracked managers' recent 13F filings from SEC EDGAR into the store, then maps any new
 * CUSIPs to tickers. Incremental: filings already stored are never fetched again and each CUSIP
 * is looked up once (not-found CUSIPs are retried after {@link #NOT_FOUND_RETRY}). A failing
 * manager is recorded on its row and never stops the others.
 */
public class ThirteenFLoader {

    static final Duration NOT_FOUND_RETRY = Duration.ofDays(30);
    private static final Logger log = LoggerFactory.getLogger(ThirteenFLoader.class);

    public record ManagerResult(String cik, int filingsLoaded, String error) { }

    public record Summary(int managers, int failed, int filingsLoaded, int cusipsMapped, List<ManagerResult> results) { }

    private final ThirteenFStore store;
    private final ThirteenFSource source;
    private final ThirteenFParser parser;
    private final CusipMapper mapper;
    private final Clock clock;
    private final int quarters;
    private final Runnable onChange;

    /**
     * @param quarters number of most recent quarters loaded per manager (one more than needed for
     *                 quarter-over-quarter changes gives point-in-time history)
     * @param onChange called after data changed (e.g. to clear the provider's cached views)
     */
    public ThirteenFLoader(ThirteenFStore store, ThirteenFSource source, ThirteenFParser parser, CusipMapper mapper,
                           Clock clock, int quarters, Runnable onChange) {
        this.store = store;
        this.source = source;
        this.parser = parser;
        this.mapper = mapper;
        this.clock = clock;
        this.quarters = Math.max(1, quarters);
        this.onChange = onChange;
    }

    /** Validate a CIK against SEC and start tracking it under SEC's registered name. Does not load filings. */
    public ThirteenFStore.Manager addManager(String rawCik) {
        String cik = normalizeCik(rawCik);
        if (store.manager(cik).isPresent()) {
            throw new IllegalArgumentException("CIK " + cik + " is already tracked");
        }
        String name = source.submissions(cik).name();
        try {
            store.addManager(cik, name, Instant.now(clock));
        } catch (DuplicateKeyException e) {
            throw new IllegalArgumentException("CIK " + cik + " is already tracked", e);
        }
        return store.manager(cik).orElseThrow();
    }

    public Summary loadAll() {
        List<ManagerResult> results = new ArrayList<>();
        for (ThirteenFStore.Manager m : store.managers()) {
            if (m.active()) {
                results.add(loadManager(m.cik()));
            }
        }
        return finish(results);
    }

    public Summary load(String rawCik) {
        return finish(List.of(loadManager(normalizeCik(rawCik))));
    }

    private Summary finish(List<ManagerResult> results) {
        int mapped = mapCusips();
        onChange.run();
        int failed = (int) results.stream().filter(r -> r.error() != null).count();
        int filings = results.stream().mapToInt(ManagerResult::filingsLoaded).sum();
        return new Summary(results.size(), failed, filings, mapped, List.copyOf(results));
    }

    ManagerResult loadManager(String cik) {
        try {
            List<FilingRef> filings = source.submissions(cik).filings();
            Set<String> known = store.accessions(cik);
            LocalDate cutoff = filings.stream().map(FilingRef::periodOfReport).max(LocalDate::compareTo)
                    .map(latest -> latest.minusMonths(3L * (quarters - 1))).orElse(LocalDate.MAX);
            int loaded = 0;
            for (FilingRef f : filings) {
                if (f.periodOfReport().isBefore(cutoff) || known.contains(f.accession())) {
                    continue;
                }
                ThirteenFSource.Documents docs = source.documents(cik, f.accession());
                ThirteenFParser.Cover cover = parser.cover(docs.primaryXml());
                store.saveFiling(cik, f, cover.amendment() ? cover.amendmentType() : null,
                        parser.holdings(docs.infoTableXml(), f.filingDate()), Instant.now(clock));
                loaded++;
            }
            store.markLoaded(cik, Instant.now(clock));
            return new ManagerResult(cik, loaded, null);
        } catch (RuntimeException e) {
            String msg = e.getClass().getSimpleName() + ": " + e.getMessage();
            log.warn("13F load failed for CIK {}: {}", cik, msg);
            store.markError(cik, msg, Instant.now(clock));
            return new ManagerResult(cik, 0, msg);
        }
    }

    /** Look up CUSIPs not yet mapped (or not found more than 30 days ago). @return number looked up */
    public int mapCusips() {
        List<String> pending = store.cusipsNeedingLookup(Instant.now(clock).minus(NOT_FOUND_RETRY));
        if (pending.isEmpty()) {
            return 0;
        }
        try {
            store.saveMappings(mapper.map(pending).values(), Instant.now(clock));
            return pending.size();
        } catch (RuntimeException e) {
            log.warn("CUSIP mapping failed for {} CUSIPs: {}", pending.size(), e.getMessage());
            return 0; // retried on the next load
        }
    }

    static String normalizeCik(String raw) {
        String digits = raw == null ? "" : raw.trim();
        if (!digits.matches("\\d{1,10}")) {
            throw new IllegalArgumentException("A CIK is 1-10 digits, got '" + raw + "'");
        }
        return String.format("%010d", Long.parseLong(digits));
    }
}
