package com.familywealth.importer.entity;

import jakarta.persistence.*;

@Entity
@Table(name = "import_warnings")
@AttributeOverride(name = "code", column = @Column(name = "warning_code", nullable = false))
public class ImportWarning extends ImportIssue {
    protected ImportWarning() {}

    public ImportWarning(Long recordId, String fieldName, String code, String message) {
        super(recordId, fieldName, code, message);
    }
}
