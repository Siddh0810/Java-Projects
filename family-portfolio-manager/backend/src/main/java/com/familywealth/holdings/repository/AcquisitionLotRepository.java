package com.familywealth.holdings.repository;

import com.familywealth.holdings.entity.AcquisitionLotEntity;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;

import java.util.List;

public interface AcquisitionLotRepository extends JpaRepository<AcquisitionLotEntity, Long> {
    List<AcquisitionLotEntity> findByHoldingIdOrderByAcquiredOnAscLotSequenceAsc(Long holdingId);

    @Modifying(flushAutomatically = true, clearAutomatically = false)
    @Query("delete from AcquisitionLotEntity l where l.holdingId = ?1")
    void deleteByHoldingId(Long holdingId);
}
