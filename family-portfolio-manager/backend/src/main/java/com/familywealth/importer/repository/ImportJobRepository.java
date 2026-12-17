package com.familywealth.importer.repository;

import com.familywealth.importer.entity.ImportJob;
import jakarta.persistence.LockModeType;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;

import java.util.Optional;

public interface ImportJobRepository extends JpaRepository<ImportJob, Long> {
    /** Imports started by any user of the household (what a family administrator sees). */
    @Query("select j from ImportJob j where j.createdBy in (select u.id from User u where u.householdId = ?1) order by j.id desc")
    Page<ImportJob> findByHousehold(Long householdId, Pageable pageable);

    @Query("select count(j) > 0 from ImportJob j where j.id = ?1 and j.createdBy in (select u.id from User u where u.householdId = ?2)")
    boolean belongsToHousehold(Long jobId, Long householdId);

    Page<ImportJob> findByCreatedByOrderByIdDesc(Long createdBy, Pageable pageable);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select j from ImportJob j where j.id = ?1")
    Optional<ImportJob> findForUpdate(Long id);
}
