package com.familywealth.importer.repository;

import com.familywealth.importer.entity.ImportDuplicateCandidate;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;

import java.util.Collection;
import java.util.List;

public interface ImportDuplicateCandidateRepository extends JpaRepository<ImportDuplicateCandidate, Long> {
    List<ImportDuplicateCandidate> findByImportRecordIdIn(Collection<Long> recordIds);

    List<ImportDuplicateCandidate> findByImportRecordId(Long recordId);

    @Modifying(flushAutomatically = true)
    @Query("delete from ImportDuplicateCandidate d where d.importRecordId in (select r.id from ImportRecord r where r.importJobId = ?1)")
    void deleteByJobId(Long jobId);
}
