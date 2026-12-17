package com.familywealth.family.repository;

import com.familywealth.family.entity.FamilyMember;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Collection;
import java.util.List;

public interface FamilyMemberRepository extends JpaRepository<FamilyMember, Long> {
    /** Every member of every household: only for system work (snapshots, schedulers), never for a user's view. */
    List<FamilyMember> findByDeletedAtIsNullOrderByIdAsc();
    List<FamilyMember> findByHouseholdIdAndDeletedAtIsNullOrderByIdAsc(Long householdId);
    List<FamilyMember> findByIdInAndHouseholdIdAndDeletedAtIsNull(Collection<Long> ids, Long householdId);
    List<FamilyMember> findByIdInAndDeletedAtIsNullOrderByIdAsc(Collection<Long> ids);
}
