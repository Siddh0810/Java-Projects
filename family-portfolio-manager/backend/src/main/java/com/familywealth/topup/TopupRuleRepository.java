package com.familywealth.topup;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface TopupRuleRepository extends JpaRepository<TopupRule, Long> {
    List<TopupRule> findByUserIdOrderByIdAsc(Long userId);
    Optional<TopupRule> findByIdAndUserId(Long id, Long userId);
    boolean existsByUserIdAndInstrumentId(Long userId, Long instrumentId);
    List<TopupRule> findByActiveTrue();
}
