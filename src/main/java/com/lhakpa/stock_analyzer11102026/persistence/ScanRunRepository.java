package com.lhakpa.stock_analyzer11102026.persistence;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface ScanRunRepository extends JpaRepository<ScanRunEntity, Long> {

    Optional<ScanRunEntity> findTopByOrderByStartedAtDesc();

    List<ScanRunEntity> findTop20ByOrderByStartedAtDesc();
}
