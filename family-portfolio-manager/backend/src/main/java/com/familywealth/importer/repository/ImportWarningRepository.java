package com.familywealth.importer.repository;

import com.familywealth.importer.entity.ImportWarning;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;

import java.util.Collection;
import java.util.List;

public interface ImportWarningRepository extends JpaRepository<ImportWarning, Long> {
    List<ImportWarning> findByImportRecordIdIn(Collection<Long> recordIds);

    @Modifying(flushAutomatically = true)
    @Query("delete from ImportWarning w where w.importRecordId in (select r.id from ImportRecord r where r.importJobId = ?1)")
    void deleteByJobId(Long jobId);
}
