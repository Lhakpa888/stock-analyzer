package com.lhakpa.stock_analyzer11102026.thirteenf;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.lhakpa.stock_analyzer11102026.provider.support.HttpErrors;
import com.lhakpa.stock_analyzer11102026.provider.support.ResilientExecutor;
import org.springframework.http.MediaType;
import org.springframework.web.client.RestClient;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * OpenFIGI v3 mapping (POST /v3/mapping), restricted to US listings ({@code exchCode=US}).
 * Limits per the OpenFIGI docs: without a key 25 requests/min of 10 jobs; with a key
 * ({@code X-OPENFIGI-APIKEY}) 250 requests/min of 100 jobs. The executor's min interval keeps
 * under the request rate; HTTP 429 is retried with backoff.
 */
public class OpenFigiCusipMapper implements CusipMapper {

    private static final String NAME = "OpenFIGI";
    private static final ObjectMapper JSON = new ObjectMapper();

    private final RestClient client;
    private final String url;
    private final String apiKey;
    private final ResilientExecutor executor;

    public OpenFigiCusipMapper(RestClient client, String url, String apiKey, ResilientExecutor executor) {
        this.client = client;
        this.url = url;
        this.apiKey = apiKey == null || apiKey.isBlank() ? null : apiKey.trim();
        this.executor = executor;
    }

    /** Jobs per request allowed for this client (10 without a key, 100 with one). */
    public int batchSize() {
        return apiKey == null ? 10 : 100;
    }

    @Override
    public Map<String, Mapping> map(List<String> cusips) {
        Map<String, Mapping> out = new LinkedHashMap<>();
        for (int i = 0; i < cusips.size(); i += batchSize()) {
            List<String> batch = cusips.subList(i, Math.min(cusips.size(), i + batchSize()));
            JsonNode results = post(batch);
            for (int j = 0; j < batch.size(); j++) {
                out.put(batch.get(j), toMapping(batch.get(j), results.path(j)));
            }
        }
        return out;
    }

    private JsonNode post(List<String> batch) {
        List<Map<String, String>> jobs = new ArrayList<>();
        batch.forEach(c -> jobs.add(Map.of("idType", "ID_CUSIP", "idValue", c, "exchCode", "US")));
        String body = executor.call(() -> HttpErrors.translate(NAME, "CUSIP batch", () -> {
            var req = client.post().uri(url).contentType(MediaType.APPLICATION_JSON);
            if (apiKey != null) {
                req = req.header("X-OPENFIGI-APIKEY", apiKey);
            }
            return req.body(jobs).retrieve().body(String.class);
        }));
        try {
            return JSON.readTree(body);
        } catch (Exception e) {
            throw new IllegalArgumentException("Unreadable OpenFIGI response: " + e.getMessage(), e);
        }
    }

    /** First US equity listing; a job with "warning"/"error" and no "data" is not found. */
    private static Mapping toMapping(String cusip, JsonNode result) {
        JsonNode data = result.path("data");
        if (!data.isArray() || data.isEmpty()) {
            return new Mapping(cusip, null, null, null, null);
        }
        JsonNode d = data.get(0);
        String ticker = d.path("ticker").asText(null);
        return new Mapping(cusip, ticker == null ? null : ticker.replace('/', '.'), d.path("name").asText(null),
                d.path("exchCode").asText(null), d.path("securityType").asText(null));
    }
}
