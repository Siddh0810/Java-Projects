package com.familywealth.family.repository;

import com.familywealth.family.entity.FamilyMemberPermission;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;

import java.util.List;

public interface FamilyMemberPermissionRepository extends JpaRepository<FamilyMemberPermission, Long> {
    List<FamilyMemberPermission> findByUserId(Long userId);

    @Modifying
    @Query("delete from FamilyMemberPermission p where p.userId = ?1")
    void deleteByUserId(Long userId);
}
