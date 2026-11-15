package com.lhakpa.stock_analyzer11102026.application;

import com.lhakpa.stock_analyzer11102026.persistence.ScanCandidateEntity;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

public record CandidateView(Long id, String ticker, String companyName, String state, int rank, double canSlimScore,
                            String assetType,
                            double technicalScore, double institutionalScore, double completenessPct, String regime,
                            Double lastPrice, LocalDate asOfDate, Double entryLevel, Double invalidationLevel,
                            Double bestRiskReward, String setupPattern, List<String> reasons, Instant createdAt) {

    public static CandidateView from(ScanCandidateEntity e) {
        return from(e, null);
    }

    public static CandidateView from(ScanCandidateEntity e, String assetType) {
        List<String> reasons = e.getReasons() == null || e.getReasons().isBlank()
                ? List.of()
                : List.of(e.getReasons().split("\\R"));
        return new CandidateView(e.getId(), e.getTicker(), e.getCompanyName(), e.getState(), e.getRank(),
                e.getCanSlimScore(), assetType,
                e.getTechnicalScore(), e.getInstitutionalScore(), e.getCompletenessPct(),
                e.getRegime(), e.getLastPrice(), e.getAsOfDate(), e.getEntryLevel(), e.getInvalidationLevel(),
                e.getBestRiskReward(), e.getSetupPattern(), reasons, e.getCreatedAt());
    }
}
