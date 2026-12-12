package com.familywealth.importer.repository;

import com.familywealth.importer.entity.ImportFile;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import java.util.List;
import java.util.Optional;

public interface ImportFileRepository extends JpaRepository<ImportFile, Long> {
    Optional<ImportFile> findFirstByImportJobId(Long jobId);

    /** Earlier jobs (not cancelled/failed) that uploaded byte-identical content. */
    @Query("""
            select f.importJobId from ImportFile f, ImportJob j
            where f.importJobId = j.id and f.sha256 = ?1 and f.importJobId <> ?2
              and j.status not in ?3
            order by f.importJobId desc""")
    List<Long> findOtherJobsWithSameContent(String sha256, Long jobId, java.util.Collection<com.familywealth.importer.entity.ImportJob.Status> excluded);
}
