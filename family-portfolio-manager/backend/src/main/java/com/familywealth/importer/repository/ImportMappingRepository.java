package com.familywealth.importer.repository;

import com.familywealth.importer.entity.ImportMapping;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface ImportMappingRepository extends JpaRepository<ImportMapping, Long> {
    List<ImportMapping> findByHouseholdId(Long householdId);

    List<ImportMapping> findByHouseholdIdOrderBySourceCodeAscMappingTypeAscSourceValueAsc(Long householdId);

    Optional<ImportMapping> findByHouseholdIdAndSourceCodeAndMappingTypeAndSourceValue(Long householdId, String sourceCode, ImportMapping.Type type, String sourceValue);

    Optional<ImportMapping> findByIdAndHouseholdId(Long id, Long householdId);
}
