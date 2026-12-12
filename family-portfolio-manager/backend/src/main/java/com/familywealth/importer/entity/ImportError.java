package com.familywealth.importer.entity;

import jakarta.persistence.*;

@Entity
@Table(name = "import_errors")
@AttributeOverride(name = "code", column = @Column(name = "error_code", nullable = false))
public class ImportError extends ImportIssue {
    protected ImportError() {}

    public ImportError(Long recordId, String fieldName, String code, String message) {
        super(recordId, fieldName, code, message);
    }
}
