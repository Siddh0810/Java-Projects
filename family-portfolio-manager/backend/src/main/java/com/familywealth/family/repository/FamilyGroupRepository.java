package com.familywealth.family.repository;

import com.familywealth.family.entity.FamilyGroup;
import org.springframework.data.jpa.repository.JpaRepository;

public interface FamilyGroupRepository extends JpaRepository<FamilyGroup, Long> {    java.util.List<com.familywealth.family.entity.FamilyGroup> findByHouseholdIdOrderByNameAsc(Long householdId);
}
