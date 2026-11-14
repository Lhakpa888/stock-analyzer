package com.lhakpa.stock_analyzer11102026.persistence;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.Instant;
import java.time.LocalDate;

/** Summary of one analysis run, kept for history and classification-change tracking. */
@Entity
@Table(name = "analysis_run")
public class AnalysisRunEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false, length = 12)
    private String ticker;

    @Column(nullable = false, length = 10)
    private String timeframe;

    @Column(nullable = false, length = 32)
    private String classification;

    @Column(name = "can_slim_score", nullable = false)
    private double canSlimScore;

    @Column(name = "technical_score", nullable = false)
    private double technicalScore;

    @Column(name = "institutional_score", nullable = false)
    private double institutionalScore;

    @Column(name = "completeness_pct", nullable = false)
    private double completenessPct;

    @Column(name = "market_regime", nullable = false, length = 16)
    private String marketRegime;

    @Column(name = "data_mode", nullable = false, length = 8)
    private String dataMode;

    @Column(name = "calculation_version", nullable = false, length = 32)
    private String calculationVersion;

    @Column(name = "as_of_date")
    private LocalDate asOfDate;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    protected AnalysisRunEntity() {
    }

    public AnalysisRunEntity(String ticker, String timeframe, String classification, double canSlimScore,
                             double technicalScore, double institutionalScore, double completenessPct,
                             String marketRegime, String dataMode, String calculationVersion, LocalDate asOfDate,
                             Instant createdAt) {
        this.ticker = ticker;
        this.timeframe = timeframe;
        this.classification = classification;
        this.canSlimScore = canSlimScore;
        this.technicalScore = technicalScore;
        this.institutionalScore = institutionalScore;
        this.completenessPct = completenessPct;
        this.marketRegime = marketRegime;
        this.dataMode = dataMode;
        this.calculationVersion = calculationVersion;
        this.asOfDate = asOfDate;
        this.createdAt = createdAt;
    }

    public Long getId() { return id; }
    public String getTicker() { return ticker; }
    public String getTimeframe() { return timeframe; }
    public String getClassification() { return classification; }
    public double getCanSlimScore() { return canSlimScore; }
    public double getTechnicalScore() { return technicalScore; }
    public double getInstitutionalScore() { return institutionalScore; }
    public double getCompletenessPct() { return completenessPct; }
    public String getMarketRegime() { return marketRegime; }
    public String getDataMode() { return dataMode; }
    public String getCalculationVersion() { return calculationVersion; }
    public LocalDate getAsOfDate() { return asOfDate; }
    public Instant getCreatedAt() { return createdAt; }
}
