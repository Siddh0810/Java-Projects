package com.familywealth.networth;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import java.util.Collection;
import java.util.List;

public interface NetWorthItemRepository extends JpaRepository<NetWorthItem, Long> {
    @Query("select i from NetWorthItem i where i.familyMemberId in ?1 and i.deletedAt is null order by i.kind, i.category, i.name")
    List<NetWorthItem> findForMembers(Collection<Long> memberIds);
}
