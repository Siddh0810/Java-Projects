package com.familywealth.networth;

import org.springframework.data.jpa.repository.JpaRepository;

import java.time.LocalDate;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

public interface NetWorthValueRepository extends JpaRepository<NetWorthValue, Long> {
    List<NetWorthValue> findByItemIdInOrderByAsOf(Collection<Long> itemIds);
    List<NetWorthValue> findByItemIdOrderByAsOfDesc(Long itemId);
    Optional<NetWorthValue> findByItemIdAndAsOf(Long itemId, LocalDate asOf);
}
