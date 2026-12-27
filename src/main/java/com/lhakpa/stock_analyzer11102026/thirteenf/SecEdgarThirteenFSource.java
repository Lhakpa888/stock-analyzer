package com.lhakpa.stock_analyzer11102026.thirteenf;

import com.lhakpa.stock_analyzer11102026.provider.support.HttpErrors;
import com.lhakpa.stock_analyzer11102026.provider.support.ResilientExecutor;
import org.springframework.http.HttpHeaders;
import org.springframework.web.client.RestClient;

/**
 * SEC EDGAR 13F documents. Fair-access policy: descriptive User-Agent with contact e-mail and at
 * most 10 requests/second (enforced by the shared {@link ResilientExecutor} min interval).
 */
public class SecEdgarThirteenFSource implements ThirteenFSource {

    private static final String NAME = "SEC EDGAR 13F";

    private final RestClient client;
    private final String submissionsBaseUrl;
    private final String archivesBaseUrl;
    private final String userAgent;
    private final ThirteenFParser parser;
    private final ResilientExecutor executor;

    public SecEdgarThirteenFSource(RestClient client, String submissionsBaseUrl, String archivesBaseUrl,
                                   String userAgent, ThirteenFParser parser, ResilientExecutor executor) {
        this.client = client;
        this.submissionsBaseUrl = submissionsBaseUrl;
        this.archivesBaseUrl = archivesBaseUrl;
        this.userAgent = userAgent;
        this.parser = parser;
        this.executor = executor;
    }

    @Override
    public ThirteenFParser.Submissions submissions(String cik) {
        return parser.submissions(get(submissionsBaseUrl + "/CIK" + padded(cik) + ".json", cik));
    }

    @Override
    public Documents documents(String cik, String accession) {
        String folder = archivesBaseUrl + "/" + Long.parseLong(cik.trim()) + "/" + accession.replace("-", "") + "/";
        String infoTable = parser.infoTableName(get(folder + "index.json", cik));
        return new Documents(get(folder + "primary_doc.xml", cik), get(folder + infoTable, cik));
    }

    static String padded(String cik) {
        return String.format("%010d", Long.parseLong(cik.trim()));
    }

    private String get(String url, String cik) {
        if (userAgent == null || userAgent.isBlank()) {
            throw new IllegalStateException("SEC EDGAR requires a User-Agent with contact e-mail; set SEC_USER_AGENT");
        }
        return executor.call(() -> HttpErrors.translate(NAME, "CIK " + cik, () -> client.get().uri(url)
                .header(HttpHeaders.USER_AGENT, userAgent).retrieve().body(String.class)));
    }
}
