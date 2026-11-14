package com.lhakpa.stock_analyzer11102026.persistence;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface AnalysisRunRepository extends JpaRepository<AnalysisRunEntity, Long> {

    List<AnalysisRunEntity> findTop50ByTickerOrderByCreatedAtDesc(String ticker);
}
