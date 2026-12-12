package com.familywealth.sip;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import java.util.Collection;
import java.util.List;

public interface SipPlanRepository extends JpaRepository<SipPlan, Long> {
    @Query("select p from SipPlan p where p.familyMemberId in ?1 and p.deletedAt is null order by p.status, p.startDate")
    List<SipPlan> findActiveForMembers(Collection<Long> memberIds);
}
