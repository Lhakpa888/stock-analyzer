package com.lhakpa.stock_analyzer11102026.thirteenf;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;

import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilderFactory;
import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Parses SEC EDGAR Form 13F documents: the manager's submissions index, a filing's folder index,
 * the cover page ({@code primary_doc.xml}) and the information table (holdings).
 *
 * <p>Information-table rules applied here:</p>
 * <ul>
 *   <li>Rows are summed per CUSIP — managers report one security in many rows (by investment
 *       discretion / other managers).</li>
 *   <li>Put/call option rows and principal-amount (PRN, debt) rows are excluded: only long shares.</li>
 *   <li>{@code value} was reported in thousands of dollars until the amended form took effect on
 *       2023-01-03; earlier filings are converted to dollars.</li>
 * </ul>
 * XML is parsed with DTDs and external entities disabled (documents come from the network).
 */
public class ThirteenFParser {

    public static final String NEW_HOLDINGS = "NEW HOLDINGS";
    public static final String RESTATEMENT = "RESTATEMENT";
    /** Filings on/after this date report value in dollars; earlier ones in thousands. */
    static final LocalDate DOLLAR_VALUES_FROM = LocalDate.of(2023, 1, 3);

    private static final DateTimeFormatter COVER_DATE = DateTimeFormatter.ofPattern("MM-dd-yyyy");
    private static final ObjectMapper JSON = new ObjectMapper();

    public record FilingRef(String accession, String form, LocalDate filingDate, LocalDate periodOfReport) { }

    public record Submissions(String cik, String name, List<FilingRef> filings) { }

    public record Cover(LocalDate periodOfReport, boolean amendment, String amendmentType) { }

    public record Holding(String cusip, String issuer, String titleOfClass, long shares, long valueUsd) { }

    /** 13F-HR and 13F-HR/A filings from {@code data.sec.gov/submissions/CIK##########.json}, newest first. */
    public Submissions submissions(String json) {
        try {
            JsonNode root = JSON.readTree(json);
            JsonNode recent = root.path("filings").path("recent");
            List<FilingRef> out = new ArrayList<>();
            JsonNode forms = recent.path("form");
            for (int i = 0; i < forms.size(); i++) {
                String form = forms.get(i).asText();
                String period = recent.path("reportDate").path(i).asText("");
                if ((form.equals("13F-HR") || form.equals("13F-HR/A")) && !period.isBlank()) {
                    out.add(new FilingRef(recent.path("accessionNumber").path(i).asText(), form,
                            LocalDate.parse(recent.path("filingDate").path(i).asText()), LocalDate.parse(period)));
                }
            }
            return new Submissions(root.path("cik").asText(), root.path("name").asText(), List.copyOf(out));
        } catch (Exception e) {
            throw new IllegalArgumentException("Unreadable SEC submissions JSON: " + e.getMessage(), e);
        }
    }

    /** The information-table file in a filing folder's {@code index.json}: the XML that is not the cover. */
    public String infoTableName(String indexJson) {
        try {
            for (JsonNode item : JSON.readTree(indexJson).path("directory").path("item")) {
                String name = item.path("name").asText();
                if (name.toLowerCase(Locale.ROOT).endsWith(".xml") && !name.equalsIgnoreCase("primary_doc.xml")) {
                    return name;
                }
            }
        } catch (Exception e) {
            throw new IllegalArgumentException("Unreadable SEC filing index: " + e.getMessage(), e);
        }
        throw new IllegalArgumentException("Filing has no information table document");
    }

    public Cover cover(String primaryDocXml) {
        Document doc = parse(primaryDocXml);
        String period = text(doc.getDocumentElement(), "reportCalendarOrQuarter");
        if (period == null) {
            throw new IllegalArgumentException("13F cover page has no reportCalendarOrQuarter");
        }
        boolean amendment = "true".equalsIgnoreCase(text(doc.getDocumentElement(), "isAmendment"));
        String type = amendment ? text(doc.getDocumentElement(), "amendmentType") : null;
        return new Cover(LocalDate.parse(period.trim(), COVER_DATE), amendment,
                type == null ? null : type.trim().toUpperCase(Locale.ROOT));
    }

    /** Holdings summed per CUSIP; {@code filingDate} decides the value units. */
    public List<Holding> holdings(String infoTableXml, LocalDate filingDate) {
        long multiplier = filingDate.isBefore(DOLLAR_VALUES_FROM) ? 1000 : 1;
        NodeList rows = parse(infoTableXml).getElementsByTagNameNS("*", "infoTable");
        Map<String, Holding> byCusip = new LinkedHashMap<>();
        for (int i = 0; i < rows.getLength(); i++) {
            Element row = (Element) rows.item(i);
            String putCall = text(row, "putCall");
            String type = text(row, "sshPrnamtType");
            String cusip = text(row, "cusip");
            if ((putCall != null && !putCall.isBlank()) || !"SH".equalsIgnoreCase(type) || cusip == null) {
                continue;
            }
            String key = cusip.trim().toUpperCase(Locale.ROOT);
            long shares = parseLong(text(row, "sshPrnamt"));
            long value = parseLong(text(row, "value")) * multiplier;
            Holding prev = byCusip.get(key);
            byCusip.put(key, prev == null
                    ? new Holding(key, trim(text(row, "nameOfIssuer")), trim(text(row, "titleOfClass")), shares, value)
                    : new Holding(key, prev.issuer(), prev.titleOfClass(), prev.shares() + shares,
                    prev.valueUsd() + value));
        }
        return List.copyOf(byCusip.values());
    }

    private static Document parse(String xml) {
        try {
            DocumentBuilderFactory f = DocumentBuilderFactory.newInstance();
            f.setNamespaceAware(true);
            f.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
            f.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
            f.setExpandEntityReferences(false);
            f.setXIncludeAware(false);
            return f.newDocumentBuilder().parse(new ByteArrayInputStream(xml.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception e) {
            throw new IllegalArgumentException("Unreadable 13F XML: " + e.getMessage(), e);
        }
    }

    /** Text of the first descendant with this local name (namespace-agnostic), or null. */
    private static String text(Element scope, String localName) {
        NodeList n = scope.getElementsByTagNameNS("*", localName);
        return n.getLength() == 0 ? null : n.item(0).getTextContent();
    }

    private static long parseLong(String s) {
        if (s == null || s.isBlank()) {
            return 0;
        }
        return Math.round(Double.parseDouble(s.trim().replace(",", "")));
    }

    private static String trim(String s) {
        return s == null ? null : s.trim();
    }
}
