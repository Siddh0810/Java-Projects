package com.familywealth.document;

import com.familywealth.account.InvestmentAccount;
import com.familywealth.account.InvestmentAccountRepository;
import com.familywealth.audit.AuditService;
import com.familywealth.auth.security.CurrentUser;
import com.familywealth.common.exception.BusinessRuleException;
import com.familywealth.common.exception.ConflictException;
import com.familywealth.common.exception.NotFoundException;
import com.familywealth.common.response.PageResponse;
import com.familywealth.document.Document.Category;
import com.familywealth.family.entity.FamilyMember;
import com.familywealth.family.repository.FamilyMemberRepository;
import com.familywealth.family.service.AccessControlService;
import com.familywealth.instrument.Instrument;
import com.familywealth.instrument.InstrumentRepository;
import com.familywealth.storage.FileStorage;
import jakarta.persistence.criteria.Predicate;
import jakarta.validation.constraints.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.time.LocalDate;
import java.util.*;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * Family documents (contract notes, statements, CAS, tax papers). Every document belongs to a family
 * member: seeing it needs view access to that member, changing or deleting it needs edit access. Files are
 * checked by content, encrypted, and every upload, download, change and deletion is audited.
 */
@Service
@Transactional(readOnly = true)
public class DocumentService {
    private final DocumentRepository repo;
    private final FileStorage storage;
    private final DocumentCrypto crypto;
    private final AccessControlService access;
    private final FamilyMemberRepository members;
    private final InvestmentAccountRepository accounts;
    private final InstrumentRepository instruments;
    private final AuditService audit;
    private final long maxBytes;

    public DocumentService(DocumentRepository repo, FileStorage storage, DocumentCrypto crypto, AccessControlService access, FamilyMemberRepository members,
                           InvestmentAccountRepository accounts, InstrumentRepository instruments, AuditService audit,
                           @Value("${app.documents.max-file-bytes:20971520}") long maxBytes) {
        this.repo = repo;
        this.storage = storage;
        this.crypto = crypto;
        this.access = access;
        this.members = members;
        this.accounts = accounts;
        this.instruments = instruments;
        this.audit = audit;
        this.maxBytes = maxBytes;
    }

    public record Meta(@NotNull Long familyMemberId, Long accountId, Long instrumentId, @NotNull Category category,
                       @Size(max = 200) String title, @PastOrPresent LocalDate documentDate, @Size(max = 1000) String notes) {}

    public record DeleteRequest(@NotBlank @Size(max = 500) String reason) {}

    public record DocumentView(Long id, Long familyMemberId, String memberName, Long accountId, String accountName, Long instrumentId,
                               String instrumentName, Category category, String title, LocalDate documentDate, String notes,
                               String originalFilename, FileInspector.FileType fileType, long sizeBytes, String sha256, Instant uploadedAt,
                               boolean canEdit) {}

    public record Status(boolean available, String problem, long maxFileBytes, List<String> allowedTypes) {}

    public record Download(String filename, String contentType, byte[] content) {}

    public Status status() {
        return new Status(crypto.isConfigured(), crypto.problem(), maxBytes, List.of("PDF", "XLSX", "XLS", "CSV"));
    }

    // ================================================================== reads

    public PageResponse<DocumentView> search(String q, Category category, Long memberId, Long accountId, Long instrumentId,
                                             LocalDate from, LocalDate to, int page, int size) {
        Set<Long> visible = access.visibleMemberIds();
        if (memberId != null) access.assertCanView(memberId);
        Specification<Document> spec = (root, query, cb) -> {
            List<Predicate> p = new ArrayList<>();
            p.add(cb.isNull(root.get("deletedAt")));
            p.add(memberId != null ? cb.equal(root.get("familyMemberId"), memberId)
                    : visible.isEmpty() ? cb.disjunction() : root.get("familyMemberId").in(visible));
            if (category != null) p.add(cb.equal(root.get("category"), category));
            if (accountId != null) p.add(cb.equal(root.get("accountId"), accountId));
            if (instrumentId != null) p.add(cb.equal(root.get("instrumentId"), instrumentId));
            if (from != null) p.add(cb.greaterThanOrEqualTo(root.get("documentDate"), from));
            if (to != null) p.add(cb.lessThanOrEqualTo(root.get("documentDate"), to));
            if (q != null && !q.isBlank()) {
                String like = "%" + q.strip().toLowerCase(Locale.ROOT).replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + "%";
                p.add(cb.or(cb.like(cb.lower(root.get("title")), like, '\\'), cb.like(cb.lower(root.get("originalFilename")), like, '\\'),
                        cb.like(cb.lower(cb.coalesce(root.get("notes"), "")), like, '\\')));
            }
            if (query != null && query.getResultType() != Long.class && query.getResultType() != long.class) {
                // newest first by the document's own date, or by upload date when it has none
                query.orderBy(cb.desc(cb.coalesce(root.get("documentDate"), cb.function("date", LocalDate.class, root.get("createdAt")))),
                        cb.desc(root.get("id")));
            }
            return cb.and(p.toArray(Predicate[]::new));
        };
        Page<Document> result = repo.findAll(spec, com.familywealth.common.response.Paging.of(page, size, 100));
        Lookups lk = lookups(result.getContent());
        Set<Long> editable = access.editableMemberIds();
        return PageResponse.of(result, d -> view(d, lk, editable));
    }

    public DocumentView get(Long id) {
        Document d = visible(id);
        return view(d, lookups(List.of(d)), access.editableMemberIds());
    }

    @Transactional
    public Download download(Long id) {
        Document d = visible(id);
        byte[] plain = crypto.decrypt(storage.read(d.getStorageKey()), d.getStorageKey());
        if (!sha256(plain).equals(d.getSha256())) throw new IllegalStateException("Document " + id + " does not match its recorded checksum");
        audit.record("DOCUMENT", d.getId(), "DOWNLOAD", null, Map.of("title", d.getTitle()), null);
        return new Download(d.getOriginalFilename(), d.getFileType().contentType, plain);
    }

    // ================================================================== writes

    @Transactional
    public DocumentView upload(Meta meta, String filename, byte[] content) {
        if (!crypto.isConfigured()) throw new BusinessRuleException("DOCUMENTS_NOT_CONFIGURED", crypto.problem());
        validate(meta);
        FileInspector.FileType type = FileInspector.inspect(filename, content, maxBytes);
        String sha = sha256(content);
        List<Document> same = repo.findBySha256AndFamilyMemberIdInAndDeletedAtIsNull(sha, access.visibleMemberIds());
        if (!same.isEmpty()) {
            Document s = same.getFirst();
            throw new ConflictException("DOCUMENT_DUPLICATE", "This file is already stored as \"" + s.getTitle() + "\" (uploaded "
                    + s.getCreatedAt().toString().substring(0, 10) + ").");
        }
        String name = FileInspector.safeName(filename);
        // The storage key is generated first so it can be bound into the encryption.
        String key = storage.reserve("documents");
        storage.write(key, crypto.encrypt(content, key));
        Document d = new Document(name, type, content.length, sha, key, DocumentCrypto.KEY_VERSION, CurrentUser.idOrNull());
        apply(d, meta, name);
        repo.saveAndFlush(d);
        audit.record("DOCUMENT", d.getId(), "UPLOAD", null, snapshot(d), null);
        return view(d, lookups(List.of(d)), access.editableMemberIds());
    }

    @Transactional
    public DocumentView update(Long id, Meta meta) {
        Document d = editable(id);
        validate(meta);
        Map<String, Object> before = snapshot(d);
        apply(d, meta, d.getOriginalFilename());
        audit.record("DOCUMENT", d.getId(), "UPDATE", before, snapshot(d), null);
        return view(d, lookups(List.of(d)), access.editableMemberIds());
    }

    /** Hides the document. The encrypted file stays in storage for the audit trail; who and why are recorded. */
    @Transactional
    public void delete(Long id, String reason) {
        Document d = editable(id);
        if (reason == null || reason.isBlank()) throw new BusinessRuleException("REASON_REQUIRED", "Give a reason for deleting the document");
        d.delete(CurrentUser.idOrNull(), reason.strip());
        audit.record("DOCUMENT", d.getId(), "DELETE", snapshot(d), null, reason.strip());
    }

    // ================================================================== helpers

    private void validate(Meta m) {
        access.assertCanEdit(m.familyMemberId());
        if (m.accountId() != null) {
            InvestmentAccount a = accounts.findById(m.accountId()).orElseThrow(() -> new NotFoundException("Account", m.accountId()));
            if (!a.isOwnedBy(m.familyMemberId())) throw new BusinessRuleException("ACCOUNT_NOT_OWNED", "That account does not belong to this family member");
        }
        if (m.instrumentId() != null) instruments.findVisible(m.instrumentId(), com.familywealth.auth.security.CurrentUser.get().householdId()).orElseThrow(() -> new NotFoundException("Instrument", m.instrumentId()));
    }

    private static void apply(Document d, Meta m, String filename) {
        d.setFamilyMemberId(m.familyMemberId());
        d.setAccountId(m.accountId());
        d.setInstrumentId(m.instrumentId());
        d.setCategory(m.category());
        String title = m.title() == null || m.title().isBlank() ? filename.replaceFirst("\\.[A-Za-z]+$", "") : m.title().strip();
        d.setTitle(title.length() > 200 ? title.substring(0, 200) : title);
        d.setDocumentDate(m.documentDate());
        d.setNotes(m.notes() == null || m.notes().isBlank() ? null : m.notes().strip());
    }

    /** Someone without access gets "not found", so a document's existence is not revealed. */
    private Document visible(Long id) {
        Document d = repo.findById(id).filter(x -> x.getDeletedAt() == null).orElseThrow(() -> new NotFoundException("Document", id));
        if (!access.visibleMemberIds().contains(d.getFamilyMemberId())) throw new NotFoundException("Document", id);
        return d;
    }

    private Document editable(Long id) {
        Document d = visible(id);
        access.assertCanEdit(d.getFamilyMemberId());
        return d;
    }

    private record Lookups(Map<Long, FamilyMember> members, Map<Long, InvestmentAccount> accounts, Map<Long, Instrument> instruments) {}

    private Lookups lookups(List<Document> docs) {
        return new Lookups(
                members.findAllById(docs.stream().map(Document::getFamilyMemberId).collect(Collectors.toSet())).stream()
                        .collect(Collectors.toMap(FamilyMember::getId, Function.identity())),
                accounts.findAllById(docs.stream().map(Document::getAccountId).filter(Objects::nonNull).collect(Collectors.toSet())).stream()
                        .collect(Collectors.toMap(InvestmentAccount::getId, Function.identity())),
                instruments.findAllById(docs.stream().map(Document::getInstrumentId).filter(Objects::nonNull).collect(Collectors.toSet())).stream()
                        .collect(Collectors.toMap(Instrument::getId, Function.identity())));
    }

    private static DocumentView view(Document d, Lookups lk, Set<Long> editable) {
        FamilyMember m = lk.members().get(d.getFamilyMemberId());
        InvestmentAccount a = d.getAccountId() == null ? null : lk.accounts().get(d.getAccountId());
        Instrument i = d.getInstrumentId() == null ? null : lk.instruments().get(d.getInstrumentId());
        return new DocumentView(d.getId(), d.getFamilyMemberId(), m == null ? null : m.getFullName(), d.getAccountId(), a == null ? null : a.getName(),
                d.getInstrumentId(), i == null ? null : i.getName(), d.getCategory(), d.getTitle(), d.getDocumentDate(), d.getNotes(),
                d.getOriginalFilename(), d.getFileType(), d.getSizeBytes(), d.getSha256(), d.getCreatedAt(), editable.contains(d.getFamilyMemberId()));
    }

    private static Map<String, Object> snapshot(Document d) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("title", d.getTitle());
        m.put("category", d.getCategory());
        m.put("familyMemberId", d.getFamilyMemberId());
        m.put("accountId", d.getAccountId());
        m.put("instrumentId", d.getInstrumentId());
        m.put("documentDate", d.getDocumentDate());
        m.put("originalFilename", d.getOriginalFilename());
        m.put("sha256", d.getSha256());
        return m;
    }

    static String sha256(byte[] content) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(content));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
