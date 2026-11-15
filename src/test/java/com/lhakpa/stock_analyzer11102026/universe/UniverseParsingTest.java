package com.lhakpa.stock_analyzer11102026.universe;

import org.junit.jupiter.api.Test;

import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;

class UniverseParsingTest {

    static final String DIR = """
        Nasdaq Traded|Symbol|Security Name|Listing Exchange|Market Category|ETF|Round Lot Size|Test Issue|Financial Status|CQS Symbol|NASDAQ Symbol|NextShares
        Y|AAPL|Apple Inc. - Common Stock|Q|Q|N|100|N|N|AAPL|AAPL|N
        Y|AAA|Alternative Access First Priority CLO Bond ETF|P| |Y|100|N||AAA|AAA|N
        Y|QQQ|Invesco QQQ Trust|Q|G|Y|100|N||QQQ|QQQ|N
        Y|NVDA|NVIDIA Corporation Common Stock|Q|Q|N|100|N|N|NVDA|NVDA|N
        Y|TSLA|Tesla, Inc. Common Stock|Q|Q|N|100|N|N|TSLA|TSLA|N
        Y|TEST|NASDAQ Test Issue Symbology Test|Q| |N|100|Y||TEST|TEST|N
        N|MSFT|Microsoft Corporation Common Stock|Q|Q|N|100|N|N|MSFT|MSFT|N
        File Creation Time: 1114202600:01||||||||
        """;

    static final String SP500_HTML = """
        <html><body>
        <table class="wikitable sortable"><tr><th>Ticker</th><th>Security</th></tr>
        <tr><td><a href="/wiki/3M">MMM</a></td><td>3M</td></tr>
        <tr><td><a href="/wiki/Apple_Inc.">AAPL</a></td><td>Apple</td></tr>
        <tr><td><a href="/wiki/Berkshire">BRK.B</a></td><td>Berkshire B</td></tr>
        </table>
        <table class="wikitable"><tr><th>Date</th><th>Added</th></tr>
        <tr><td>2024-01-01</td><td>XYZ</td></tr></table>
        </body></html>
        """;

    @Test
    void nasdaqTradedClassifiesStockAndEtfSkipsTestIssues() {
        NasdaqTradedParser.Result r = NasdaqTradedParser.parse(DIR, Instant.EPOCH);

        assertThat(r.rowsRead()).isEqualTo(7);
        assertThat(r.testIssuesSkipped()).isEqualTo(1);
        assertThat(r.symbols()).hasSize(6);
        SymbolMaster aapl = r.symbols().stream().filter(m -> m.symbol().equals("AAPL")).findFirst().orElseThrow();
        assertThat(aapl.assetType()).isEqualTo(SymbolMaster.AssetType.STOCK);
        assertThat(aapl.listingExchange()).isEqualTo("Q");
        assertThat(aapl.active()).isTrue();
        SymbolMaster qqq = r.symbols().stream().filter(m -> m.symbol().equals("QQQ")).findFirst().orElseThrow();
        assertThat(qqq.assetType()).isEqualTo(SymbolMaster.AssetType.ETF);
        SymbolMaster msft = r.symbols().stream().filter(m -> m.symbol().equals("MSFT")).findFirst().orElseThrow();
        assertThat(msft.active()).isFalse(); // Nasdaq Traded = N
        assertThat(r.symbols().stream().map(SymbolMaster::symbol)).doesNotContain("TEST");
    }

    @Test
    void wikipediaParserExtractsOnlyFirstSymbolTable() {
        assertThat(WikipediaConstituentsParser.tickers(SP500_HTML))
                .containsExactly("MMM", "AAPL", "BRK.B");
    }

    @Test
    void wikipediaParserReturnsEmptyWithoutSymbolTable() {
        assertThat(WikipediaConstituentsParser.tickers("<html><body><p>no table</p></body></html>"))
                .isEmpty();
    }

    @Test
    void parserHandlesRealisticNasdaq100Header() {
        String html = "<table class=\"wikitable sortable\"><tr><th>Ticker</th><th>Company</th></tr>"
                + "<tr><td>NVDA</td><td>Nvidia</td></tr><tr><td><a>MSFT</a></td><td>Microsoft</td></tr>"
                + "</table>";
        assertThat(WikipediaConstituentsParser.tickers(html)).containsExactly("NVDA", "MSFT");
    }
}
