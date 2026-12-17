package com.familywealth.marketdata.refresh;

import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

import java.time.Instant;
import java.util.List;

public interface MarketDataRunRepository extends JpaRepository<MarketDataRun, Long> {
    List<MarketDataRun> findByOrderByIdDesc(Pageable pageable);

    List<MarketDataRun> findByStatusAndHeartbeatAtBefore(MarketDataRun.Status status, Instant before);

    boolean existsByStatus(MarketDataRun.Status status);

    java.util.Optional<MarketDataRun> findFirstByTypeAndStatusInOrderByIdDesc(MarketDataRun.Type type, java.util.Collection<MarketDataRun.Status> statuses);
}
