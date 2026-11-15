package com.lhakpa.stock_analyzer11102026.universe;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Extracts tickers from a Wikipedia index-constituents page. The constituents table is the first
 * {@code wikitable} whose header row contains a "Symbol" or "Ticker" column; the ticker is the text
 * of the row's first {@code td}. Deterministic over the rendered HTML — no third-party parser.
 */
public final class WikipediaConstituentsParser {

    private static final Pattern TABLE = Pattern.compile("<table[^>]*wikitable[^>]*>(.*?)</table>",
            Pattern.DOTALL | Pattern.CASE_INSENSITIVE);
    private static final Pattern ROW = Pattern.compile("<tr[^>]*>(.*?)</tr>",
            Pattern.DOTALL | Pattern.CASE_INSENSITIVE);
    private static final Pattern HEADER_CELL = Pattern.compile("<th[^>]*>(.*?)</th>",
            Pattern.DOTALL | Pattern.CASE_INSENSITIVE);
    private static final Pattern FIRST_CELL = Pattern.compile("<td[^>]*>(.*?)</td>",
            Pattern.DOTALL | Pattern.CASE_INSENSITIVE);
    private static final Pattern TAG = Pattern.compile("<[^>]+>");
    private static final Pattern TICKER = Pattern.compile("^[A-Z][A-Z.\\-]{0,7}$");

    private WikipediaConstituentsParser() { }

    /** Returns distinct constituent tickers in table order; empty if no symbol table is found. */
    public static List<String> tickers(String html) {
        Matcher tm = TABLE.matcher(html);
        while (tm.find()) {
            String table = tm.group(1);
            Matcher rm = ROW.matcher(table);
            boolean firstRow = true;
            boolean isConstituentTable = false;
            LinkedHashSet<String> out = new LinkedHashSet<>();
            while (rm.find()) {
                String row = rm.group(1);
                if (firstRow) {
                    firstRow = false;
                    Matcher hm = HEADER_CELL.matcher(row);
                    while (hm.find()) {
                        String h = text(hm.group(1)).toUpperCase(Locale.ROOT);
                        if (h.contains("SYMBOL") || h.contains("TICKER")) {
                            isConstituentTable = true;
                            break;
                        }
                    }
                    if (!isConstituentTable) {
                        break; // move to next table
                    }
                    continue;
                }
                Matcher cm = FIRST_CELL.matcher(row);
                if (cm.find()) {
                    String ticker = text(cm.group(1)).toUpperCase(Locale.ROOT).replace(' ', '.');
                    if (TICKER.matcher(ticker).matches()) {
                        out.add(ticker);
                    }
                }
            }
            if (!out.isEmpty()) {
                return List.copyOf(out);
            }
        }
        return List.of();
    }

    private static String text(String html) {
        return TAG.matcher(html).replaceAll("").replace("&amp;", "&").trim();
    }
}
