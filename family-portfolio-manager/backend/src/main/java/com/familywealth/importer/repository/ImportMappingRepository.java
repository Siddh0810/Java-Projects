package com.familywealth.importer.repository;

import com.familywealth.importer.entity.ImportMapping;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface ImportMappingRepository extends JpaRepository<ImportMapping, Long> {
    List<ImportMapping> findBySourceCode(String sourceCode);

    List<ImportMapping> findAllByOrderBySourceCodeAscMappingTypeAscSourceValueAsc();

    Optional<ImportMapping> findBySourceCodeAndMappingTypeAndSourceValue(String sourceCode, ImportMapping.Type type, String sourceValue);
}
