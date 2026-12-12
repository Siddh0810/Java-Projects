package com.familywealth.importer.repository;

import com.familywealth.importer.entity.ImportRecord;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;

import java.util.Collection;
import java.util.List;

public interface ImportRecordRepository extends JpaRepository<ImportRecord, Long> {
    List<ImportRecord> findByImportJobIdOrderByRowNumberAsc(Long jobId);

    Page<ImportRecord> findByImportJobIdOrderByRowNumberAsc(Long jobId, Pageable pageable);

    Page<ImportRecord> findByImportJobIdAndStatusInOrderByRowNumberAsc(Long jobId, Collection<ImportRecord.Status> statuses, Pageable pageable);

    @Modifying(flushAutomatically = true)
    @Query("delete from ImportRecord r where r.importJobId = ?1")
    void deleteByJobId(Long jobId);
}
