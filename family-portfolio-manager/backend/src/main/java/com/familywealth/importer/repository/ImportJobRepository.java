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
    Page<ImportJob> findAllByOrderByIdDesc(Pageable pageable);

    Page<ImportJob> findByCreatedByOrderByIdDesc(Long createdBy, Pageable pageable);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select j from ImportJob j where j.id = ?1")
    Optional<ImportJob> findForUpdate(Long id);
}
