package com.familywealth.holdings.repository;

import com.familywealth.holdings.entity.LotDisposalEntity;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;

import java.time.LocalDate;
import java.util.Collection;
import java.util.List;

public interface LotDisposalRepository extends JpaRepository<LotDisposalEntity, Long> {
    List<LotDisposalEntity> findByHoldingIdOrderByDisposedOnAscIdAsc(Long holdingId);

    @Query("select d from LotDisposalEntity d where d.holdingId in ?1 and d.disposedOn between ?2 and ?3 order by d.disposedOn, d.id")
    List<LotDisposalEntity> findForHoldingsBetween(Collection<Long> holdingIds, LocalDate from, LocalDate to);

    @Modifying(flushAutomatically = true, clearAutomatically = false)
    @Query("delete from LotDisposalEntity d where d.holdingId = ?1")
    void deleteByHoldingId(Long holdingId);
}
