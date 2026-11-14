package com.lhakpa.stock_analyzer11102026.persistence;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface ScanCandidateRepository extends JpaRepository<ScanCandidateEntity, Long> {

    List<ScanCandidateEntity> findByScanRunIdOrderByRankAsc(Long scanRunId);
}
