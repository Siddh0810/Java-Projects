package com.familywealth.importer.entity;

import jakarta.persistence.*;

/** Common shape of import_errors and import_warnings. */
@MappedSuperclass
public abstract class ImportIssue {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @Column(name = "import_record_id", nullable = false)
    private Long importRecordId;
    @Column(name = "field_name")
    private String fieldName;
    private String code;
    @Column(nullable = false)
    private String message;

    protected ImportIssue() {}

    protected ImportIssue(Long recordId, String fieldName, String code, String message) {
        this.importRecordId = recordId;
        this.fieldName = fieldName;
        this.code = code;
        this.message = message.length() > 500 ? message.substring(0, 500) : message;
    }

    public Long getId() { return id; }
    public Long getImportRecordId() { return importRecordId; }
    public String getFieldName() { return fieldName; }
    public String getCode() { return code; }
    public String getMessage() { return message; }
}
