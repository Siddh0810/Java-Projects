package com.familywealth.holdings.repository;

import com.familywealth.holdings.entity.Holding;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

public interface HoldingRepository extends JpaRepository<Holding, Long> {
    Optional<Holding> findByFamilyMemberIdAndAccountIdAndInstrumentId(Long memberId, Long accountId, Long instrumentId);

    @Query("select h from Holding h where h.familyMemberId in ?1")
    List<Holding> findByMembers(Collection<Long> memberIds);

    @Query("select distinct h.instrumentId from Holding h where h.quantity > 0")
    List<Long> findHeldInstrumentIds();
}
