package com.lhakpa.stock_analyzer11102026.persistence;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.Instant;
import java.time.LocalDate;

/** One ranked radar candidate produced by a scan run. */
@Entity
@Table(name = "scan_candidate")
public class ScanCandidateEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "scan_run_id", nullable = false)
    private Long scanRunId;

    @Column(nullable = false, length = 12)
    private String ticker;

    @Column(name = "company_name", length = 200)
    private String companyName;

    @Column(nullable = false, length = 24)
    private String state;

    @Column(nullable = false)
    private int rank;

    @Column(name = "can_slim_score", nullable = false)
    private double canSlimScore;

    @Column(name = "technical_score", nullable = false)
    private double technicalScore;

    @Column(name = "institutional_score", nullable = false)
    private double institutionalScore;

    @Column(name = "completeness_pct", nullable = false)
    private double completenessPct;

    @Column(nullable = false, length = 16)
    private String regime;

    @Column(name = "last_price")
    private Double lastPrice;

    @Column(name = "as_of_date")
    private LocalDate asOfDate;

    @Column(name = "entry_level")
    private Double entryLevel;

    @Column(name = "invalidation_level")
    private Double invalidationLevel;

    @Column(name = "best_risk_reward")
    private Double bestRiskReward;

    @Column(name = "setup_pattern", length = 32)
    private String setupPattern;

    @Column(name = "reasons", columnDefinition = "TEXT")
    private String reasons;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    protected ScanCandidateEntity() {
    }

    public ScanCandidateEntity(Long scanRunId, String ticker, String companyName, String state, int rank,
                               double canSlimScore,
                               double technicalScore, double institutionalScore, double completenessPct,
                               String regime, Double lastPrice, LocalDate asOfDate, Double entryLevel,
                               Double invalidationLevel, Double bestRiskReward, String setupPattern, String reasons,
                               Instant createdAt) {
        this.scanRunId = scanRunId;
        this.ticker = ticker;
        this.companyName = companyName;
        this.state = state;
        this.rank = rank;
        this.canSlimScore = canSlimScore;
        this.technicalScore = technicalScore;
        this.institutionalScore = institutionalScore;
        this.completenessPct = completenessPct;
        this.regime = regime;
        this.lastPrice = lastPrice;
        this.asOfDate = asOfDate;
        this.entryLevel = entryLevel;
        this.invalidationLevel = invalidationLevel;
        this.bestRiskReward = bestRiskReward;
        this.setupPattern = setupPattern;
        this.reasons = reasons;
        this.createdAt = createdAt;
    }

    public Long getId() { return id; }
    public Long getScanRunId() { return scanRunId; }
    public String getTicker() { return ticker; }
    public String getCompanyName() { return companyName; }
    public String getState() { return state; }
    public int getRank() { return rank; }
    public double getCanSlimScore() { return canSlimScore; }
    public double getTechnicalScore() { return technicalScore; }
    public double getInstitutionalScore() { return institutionalScore; }
    public double getCompletenessPct() { return completenessPct; }
    public String getRegime() { return regime; }
    public Double getLastPrice() { return lastPrice; }
    public LocalDate getAsOfDate() { return asOfDate; }
    public Double getEntryLevel() { return entryLevel; }
    public Double getInvalidationLevel() { return invalidationLevel; }
    public Double getBestRiskReward() { return bestRiskReward; }
    public String getSetupPattern() { return setupPattern; }
    public String getReasons() { return reasons; }
    public Instant getCreatedAt() { return createdAt; }
}
