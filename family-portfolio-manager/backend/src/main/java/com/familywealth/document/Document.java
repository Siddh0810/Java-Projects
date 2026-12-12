package com.familywealth.document;

import com.familywealth.common.entity.Auditable;
import jakarta.persistence.*;

import java.time.Instant;
import java.time.LocalDate;

@Entity
@Table(name = "documents")
public class Document extends Auditable {
    public enum Category { CONTRACT_NOTE, MF_STATEMENT, CAS, CAPITAL_GAINS, DIVIDEND, ACCOUNT_STATEMENT, TAX, OTHER }

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @Column(name = "family_member_id", nullable = false)
    private Long familyMemberId;
    @Column(name = "account_id")
    private Long accountId;
    @Column(name = "instrument_id")
    private Long instrumentId;
    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private Category category;
    @Column(nullable = false)
    private String title;
    @Column(name = "document_date")
    private LocalDate documentDate;
    private String notes;
    @Column(name = "original_filename", nullable = false, updatable = false)
    private String originalFilename;
    @Enumerated(EnumType.STRING)
    @Column(name = "file_type", nullable = false, updatable = false)
    private FileInspector.FileType fileType;
    @Column(name = "size_bytes", nullable = false, updatable = false)
    private long sizeBytes;
    @Column(nullable = false, updatable = false)
    private String sha256;
    @Column(name = "storage_key", nullable = false, updatable = false)
    private String storageKey;
    @Column(name = "key_version", nullable = false, updatable = false)
    private int keyVersion;
    @Column(name = "uploaded_by", updatable = false)
    private Long uploadedBy;
    @Column(name = "deleted_at")
    private Instant deletedAt;
    @Column(name = "deleted_by")
    private Long deletedBy;
    @Column(name = "delete_reason")
    private String deleteReason;

    protected Document() {}

    public Document(String originalFilename, FileInspector.FileType fileType, long sizeBytes, String sha256, String storageKey, int keyVersion, Long uploadedBy) {
        this.originalFilename = originalFilename;
        this.fileType = fileType;
        this.sizeBytes = sizeBytes;
        this.sha256 = sha256;
        this.storageKey = storageKey;
        this.keyVersion = keyVersion;
        this.uploadedBy = uploadedBy;
    }

    public void delete(Long by, String reason) {
        deletedAt = Instant.now();
        deletedBy = by;
        deleteReason = reason;
    }

    public Long getId() { return id; }
    public Long getFamilyMemberId() { return familyMemberId; }
    public void setFamilyMemberId(Long v) { familyMemberId = v; }
    public Long getAccountId() { return accountId; }
    public void setAccountId(Long v) { accountId = v; }
    public Long getInstrumentId() { return instrumentId; }
    public void setInstrumentId(Long v) { instrumentId = v; }
    public Category getCategory() { return category; }
    public void setCategory(Category v) { category = v; }
    public String getTitle() { return title; }
    public void setTitle(String v) { title = v; }
    public LocalDate getDocumentDate() { return documentDate; }
    public void setDocumentDate(LocalDate v) { documentDate = v; }
    public String getNotes() { return notes; }
    public void setNotes(String v) { notes = v; }
    public String getOriginalFilename() { return originalFilename; }
    public FileInspector.FileType getFileType() { return fileType; }
    public long getSizeBytes() { return sizeBytes; }
    public String getSha256() { return sha256; }
    public String getStorageKey() { return storageKey; }
    public Long getUploadedBy() { return uploadedBy; }
    public Instant getDeletedAt() { return deletedAt; }
}
