package com.familywealth.importer.repository;

import com.familywealth.importer.entity.ImportError;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;

import java.util.Collection;
import java.util.List;

public interface ImportErrorRepository extends JpaRepository<ImportError, Long> {
    List<ImportError> findByImportRecordIdIn(Collection<Long> recordIds);

    @Modifying(flushAutomatically = true)
    @Query("delete from ImportError e where e.importRecordId in (select r.id from ImportRecord r where r.importJobId = ?1)")
    void deleteByJobId(Long jobId);
}
