package com.familywealth.family.repository;

import com.familywealth.family.entity.FamilyMember;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Collection;
import java.util.List;

public interface FamilyMemberRepository extends JpaRepository<FamilyMember, Long> {
    List<FamilyMember> findByDeletedAtIsNullOrderByIdAsc();
    List<FamilyMember> findByIdInAndDeletedAtIsNullOrderByIdAsc(Collection<Long> ids);
}
