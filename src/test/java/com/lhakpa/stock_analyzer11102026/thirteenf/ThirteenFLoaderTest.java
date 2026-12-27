package com.lhakpa.stock_analyzer11102026.thirteenf;

import com.lhakpa.stock_analyzer11102026.thirteenf.ThirteenFParser.FilingRef;
import com.lhakpa.stock_analyzer11102026.thirteenf.ThirteenFParser.Submissions;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

import static com.lhakpa.stock_analyzer11102026.thirteenf.ThirteenFParserTest.fixture;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Loader over H2 with a scripted SEC source (real Berkshire documents) and a counting CUSIP mapper. */
class ThirteenFLoaderTest {

    static final String BRK = "0001067983";
    static final FilingRef Q3 = new FilingRef("0001193125-26-463399", "13F-HR", LocalDate.of(2026, 11, 16),
            LocalDate.of(2026, 9, 30));

    ThirteenFStore store;
    final Map<String, Submissions> submissions = new HashMap<>();
    final Map<String, ThirteenFSource.Documents> documents = new HashMap<>();
    final List<String> documentRequests = new ArrayList<>();
    final AtomicInteger mapperCalls = new AtomicInteger();
    final AtomicInteger changeNotifications = new AtomicInteger();
    ThirteenFLoader loader;

    @BeforeEach
    void setUp() {
        DriverManagerDataSource ds = new DriverManagerDataSource(
                "jdbc:h2:mem:13fl-" + UUID.randomUUID() + ";MODE=PostgreSQL;DB_CLOSE_DELAY=-1", "sa", "");
        Flyway.configure().dataSource(ds).load().migrate();
        JdbcTemplate jdbc = new JdbcTemplate(ds);
        jdbc.update("DELETE FROM institutional_manager"); // tests choose their own managers
        store = new ThirteenFStore(jdbc);

        ThirteenFSource source = new ThirteenFSource() {
            @Override
            public Submissions submissions(String cik) {
                Submissions s = submissions.get(cik);
                if (s == null) {
                    throw new IllegalStateException("SEC unavailable for " + cik);
                }
                return s;
            }

            @Override
            public Documents documents(String cik, String accession) {
                documentRequests.add(accession);
                return documents.get(accession);
            }
        };
        CusipMapper mapper = cusips -> {
            mapperCalls.incrementAndGet();
            Map<String, CusipMapper.Mapping> m = new HashMap<>();
            cusips.forEach(c -> m.put(c, new CusipMapper.Mapping(c, c.equals("037833100") ? "AAPL" : null,
                    null, null, null)));
            return m;
        };
        loader = new ThirteenFLoader(store, source, new ThirteenFParser(), mapper,
                Clock.fixed(Instant.parse("2026-11-29T12:00:00Z"), ZoneOffset.UTC), 2, changeNotifications::incrementAndGet);

        submissions.put(BRK, new Submissions(BRK, "BERKSHIRE HATHAWAY INC", List.of(Q3,
                new FilingRef("0000950123-25-008361", "13F-HR/A", LocalDate.of(2025, 8, 14), LocalDate.of(2025, 3, 31)))));
        documents.put(Q3.accession(), new ThirteenFSource.Documents(fixture("brk-2026q3-primary.xml"),
                fixture("brk-2026q3-infotable.xml")));
        store.addManager(BRK, "Berkshire Hathaway Inc", Instant.EPOCH);
    }

    @Test
    @DisplayName("loads filings in the quarter window, skips older ones, records status and maps CUSIPs")
    void loadsRecentQuartersAndMapsCusips() {
        ThirteenFLoader.Summary s = loader.loadAll();

        assertThat(s.filingsLoaded()).isEqualTo(1); // 2025-03-31 amendment is outside the 2-quarter window
        assertThat(documentRequests).containsExactly(Q3.accession());
        assertThat(store.filings(BRK)).singleElement().satisfies(f -> assertThat(f.holdings()).hasSize(30));
        assertThat(store.manager(BRK).orElseThrow().lastLoadedAt()).isNotNull();
        assertThat(s.cusipsMapped()).isEqualTo(30);
        assertThat(store.cusipsForTicker("AAPL")).containsExactly("037833100");
        assertThat(changeNotifications.get()).isEqualTo(1);
    }

    @Test
    @DisplayName("a second load fetches nothing already stored and looks up no CUSIP twice")
    void reloadIsIncremental() {
        loader.loadAll();
        int calls = mapperCalls.get();
        documentRequests.clear();

        ThirteenFLoader.Summary again = loader.loadAll();

        assertThat(again.filingsLoaded()).isZero();
        assertThat(documentRequests).isEmpty();
        assertThat(mapperCalls.get()).isEqualTo(calls);
    }

    @Test
    @DisplayName("one failing manager is recorded and does not stop the others")
    void failingManagerIsIsolated() {
        store.addManager("0000000002", "Broken Capital", Instant.EPOCH); // no submissions → source throws

        ThirteenFLoader.Summary s = loader.loadAll();

        assertThat(s.failed()).isEqualTo(1);
        assertThat(s.filingsLoaded()).isEqualTo(1);
        assertThat(store.manager("0000000002").orElseThrow().lastError()).contains("SEC unavailable");
        assertThat(store.manager(BRK).orElseThrow().lastError()).isNull();
    }

    @Test
    void addManagerValidatesTheCikAndTakesTheNameFromSec() {
        submissions.put("0001336528", new Submissions("0001336528", "Pershing Square Capital Management, L.P.", List.of()));
        assertThat(loader.addManager("1336528").name()).isEqualTo("Pershing Square Capital Management, L.P.");
        assertThat(store.manager("0001336528")).isPresent();
        assertThatThrownBy(() -> loader.addManager("abc")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> loader.addManager("1336528")).isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("already");
    }
}
