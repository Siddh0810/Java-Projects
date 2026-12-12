package com.familywealth.document;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;

import java.util.Collection;
import java.util.List;

public interface DocumentRepository extends JpaRepository<Document, Long>, JpaSpecificationExecutor<Document> {
    List<Document> findBySha256AndFamilyMemberIdInAndDeletedAtIsNull(String sha256, Collection<Long> memberIds);
}
