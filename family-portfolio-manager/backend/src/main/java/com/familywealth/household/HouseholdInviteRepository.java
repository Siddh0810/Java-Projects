package com.familywealth.household;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface HouseholdInviteRepository extends JpaRepository<HouseholdInvite, Long> {
    Optional<HouseholdInvite> findByTokenHash(String tokenHash);

    /** Locks the invite until the transaction ends, so two sign-ups cannot both use it. */
    @org.springframework.data.jpa.repository.Lock(jakarta.persistence.LockModeType.PESSIMISTIC_WRITE)
    @org.springframework.data.jpa.repository.Query("select i from HouseholdInvite i where i.tokenHash = ?1")
    Optional<HouseholdInvite> findForUpdate(String tokenHash);
    List<HouseholdInvite> findTop100ByOrderByIdDesc();
}
