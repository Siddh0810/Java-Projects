package com.familywealth.importer.entity;

import jakarta.persistence.*;

import java.time.Instant;

@Entity
@Table(name = "import_files")
public class ImportFile {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @Column(name = "import_job_id", nullable = false)
    private Long importJobId;
    @Column(name = "original_filename", nullable = false)
    private String originalFilename;
    @Column(name = "content_type", nullable = false)
    private String contentType;
    @Column(name = "size_bytes", nullable = false)
    private long sizeBytes;
    @Column(nullable = false, columnDefinition = "bpchar(64)")
    private String sha256;
    @Column(name = "storage_key", nullable = false)
    private String storageKey;
    @Column(name = "uploaded_by")
    private Long uploadedBy;
    @Column(name = "uploaded_at", nullable = false)
    private Instant uploadedAt = Instant.now();

    protected ImportFile() {}

    public ImportFile(Long jobId, String originalFilename, String contentType, long sizeBytes, String sha256, String storageKey, Long uploadedBy) {
        this.importJobId = jobId;
        this.originalFilename = originalFilename;
        this.contentType = contentType;
        this.sizeBytes = sizeBytes;
        this.sha256 = sha256;
        this.storageKey = storageKey;
        this.uploadedBy = uploadedBy;
    }

    public Long getId() { return id; }
    public Long getImportJobId() { return importJobId; }
    public String getOriginalFilename() { return originalFilename; }
    public String getContentType() { return contentType; }
    public long getSizeBytes() { return sizeBytes; }
    public String getSha256() { return sha256; }
    public String getStorageKey() { return storageKey; }
    public Instant getUploadedAt() { return uploadedAt; }
}
