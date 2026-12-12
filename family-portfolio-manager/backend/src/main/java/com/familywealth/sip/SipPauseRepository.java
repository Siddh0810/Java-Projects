package com.familywealth.sip;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Collection;
import java.util.List;

public interface SipPauseRepository extends JpaRepository<SipPause, Long> {
    List<SipPause> findBySipPlanIdInOrderByFromDate(Collection<Long> planIds);
}
