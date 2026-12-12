package com.familywealth.importer.repository;

import com.familywealth.importer.entity.ImportReconciliationResult;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;

import java.util.List;

public interface ImportReconciliationResultRepository extends JpaRepository<ImportReconciliationResult, Long> {
    List<ImportReconciliationResult> findByImportJobIdOrderByIdAsc(Long jobId);

    @Modifying(flushAutomatically = true)
    @Query("delete from ImportReconciliationResult r where r.importJobId = ?1")
    void deleteByJobId(Long jobId);
}
