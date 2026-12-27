package com.lhakpa.stock_analyzer11102026.analysis.scoring;

import java.util.ArrayList;
import java.util.List;

/**
 * Accumulates raw sub-criterion points on the component's reference scale and rescales them to the configured weight.
 */
public final class ScoreBuilder {

    private final String key;
    private final String name;
    private final double referenceMax;
    private final double weight;
    private double raw;
    private int available;
    private int expected;
    private final List<String> evidence = new ArrayList<>();
    private final List<String> warnings = new ArrayList<>();
    private final List<String> missing = new ArrayList<>();
    private final List<String> noSource = new ArrayList<>();

    public ScoreBuilder(String key, String name, double referenceMax, double weight) {
        this.key = key;
        this.name = name;
        this.referenceMax = referenceMax;
        this.weight = weight;
    }

    public ScoreBuilder award(double points, String why) {
        raw += points;
        evidence.add(why);
        return this;
    }

    public ScoreBuilder available() {
        available++;
        expected++;
        return this;
    }

    public ScoreBuilder missing(String metric) {
        expected++;
        missing.add(metric);
        return this;
    }

    /** A missing input the app has no data source for; still counted as missing. */
    public ScoreBuilder noSource(String metric) {
        missing(metric);
        noSource.add(metric);
        return this;
    }

    public ScoreBuilder warn(String warning) {
        warnings.add(warning);
        return this;
    }

    public ComponentScore build() {
        double clamped = Math.max(0, Math.min(raw, referenceMax));
        double points = referenceMax == 0 ? 0 : round2(clamped * weight / referenceMax);
        ComponentScore.Status status;
        if (available == 0) {
            status = ComponentScore.Status.INSUFFICIENT_DATA;
        } else if (clamped / referenceMax >= 0.7) {
            status = ComponentScore.Status.PASS;
        } else if (clamped / referenceMax >= 0.35) {
            status = ComponentScore.Status.PARTIAL;
        } else {
            status = ComponentScore.Status.FAIL;
        }
        return new ComponentScore(key, name, points, weight, status, evidence, warnings, missing, expected, available, noSource);
    }

    public static double round2(double v) {
        return Math.round(v * 100.0) / 100.0;
    }
}
