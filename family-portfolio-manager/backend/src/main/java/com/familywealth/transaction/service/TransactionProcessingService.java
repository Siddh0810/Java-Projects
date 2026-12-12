package com.familywealth.transaction.service;

import com.familywealth.account.AccountService;
import com.familywealth.account.InvestmentAccount;
import com.familywealth.audit.AuditService;
import com.familywealth.auth.security.CurrentUser;
import com.familywealth.common.exception.BusinessRuleException;
import com.familywealth.common.exception.ConflictException;
import com.familywealth.common.exception.NotFoundException;
import com.familywealth.common.money.FinancialMath;
import com.familywealth.family.service.AccessControlService;
import com.familywealth.holdings.service.HoldingsCalculationService;
import com.familywealth.holdings.service.PositionKey;
import com.familywealth.instrument.Instrument;
import com.familywealth.instrument.InstrumentService;
import com.familywealth.transaction.domain.*;
import com.familywealth.transaction.dto.TransactionDtos.*;
import com.familywealth.transaction.entity.LedgerTransaction;
import com.familywealth.transaction.repository.LedgerTransactionRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.*;

import static com.familywealth.holdings.service.HoldingsCalculationService.keyOf;

/**
 * The single entry point for creating, correcting and reversing ledger transactions.
 * <p>
 * Each operation runs in one database transaction: the ledger rows, the rebuilt holdings
 * projection and the audit entries commit together, or nothing does. Affected positions are
 * serialized with PostgreSQL advisory locks, and the whole position history is replayed, so a
 * back-dated or corrected entry that would make any later sale invalid is rejected.
 */
@Service
public class TransactionProcessingService {
    private final LedgerTransactionRepository repo;
    private final TransactionValidator validator;
    private final HoldingsCalculationService holdings;
    private final AccessControlService access;
    private final AccountService accounts;
    private final InstrumentService instruments;
    private final AuditService audit;
    private final com.familywealth.snapshot.SnapshotInvalidator snapshots;

    public TransactionProcessingService(LedgerTransactionRepository repo, TransactionValidator validator,
                                        HoldingsCalculationService holdings, AccessControlService access,
                                        AccountService accounts, InstrumentService instruments, AuditService audit,
                                        com.familywealth.snapshot.SnapshotInvalidator snapshots) {
        this.snapshots = snapshots;
        this.repo = repo;
        this.validator = validator;
        this.holdings = holdings;
        this.access = access;
        this.accounts = accounts;
        this.instruments = instruments;
        this.audit = audit;
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public PostingResult post(TransactionRequest req, PostingContext ctx) {
        if (ctx.idempotencyKey() != null) {
            Optional<LedgerTransaction> existing = repo.findByIdempotencyKey(ctx.idempotencyKey());
            if (existing.isPresent()) {
                LedgerTransaction e = existing.get();
                access.assertCanView(e.getFamilyMemberId());
                if (!e.getFamilyMemberId().equals(req.familyMemberId()) || !e.getAccountId().equals(req.accountId()) || e.getType() != req.type()) {
                    throw new ConflictException("IDEMPOTENCY_KEY_REUSED", "This idempotency key was already used for a different transaction");
                }
                return new PostingResult(view(e), true);
            }
        }
        access.assertCanEdit(req.familyMemberId());
        InvestmentAccount account = accounts.load(req.accountId());
        Instrument instrument = req.instrumentId() == null ? null : instruments.load(req.instrumentId());
        LedgerTransaction t = validator.toEntity(req, account, instrument);
        t.setSource(ctx.source());
        t.setIdempotencyKey(ctx.idempotencyKey());
        t.setImportRecordId(ctx.importRecordId());
        assertNoDuplicateExternalRef(t, null);
        stamp(t);

        PositionKey key = keyOf(t);
        if (key != null) holdings.lock(List.of(key));
        repo.saveAndFlush(t);
        if (key != null) holdings.rebuildPositions(List.of(key));
        snapshots.member(t.getFamilyMemberId(), t.getTradeDate());
        audit.record("TRANSACTION", t.getId(), "CREATE", null, view(t), null);
        return new PostingResult(view(t), false);
    }

    /**
     * Corrects a transaction: the original is kept (SUPERSEDED) and a new ACTIVE version is created.
     * Both the old and new positions are rebuilt from the full ledger.
     */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public TransactionView correct(Long id, CorrectionRequest req) {
        LedgerTransaction original = loadActive(id);
        access.assertCanEdit(original.getFamilyMemberId());
        if (original.getLeg() != null && (original.getLinkedTransactionId() != null || !repo.findActiveLinkedTo(List.of(id)).isEmpty())) {
            throw new BusinessRuleException("LINKED_TRANSACTION",
                    "This is one leg of a linked movement (transfer/merger/demerger). Reverse it and record it again.");
        }
        TransactionRequest r = req.transaction();
        access.assertCanEdit(r.familyMemberId());
        InvestmentAccount account = accounts.load(r.accountId());
        Instrument instrument = r.instrumentId() == null ? null : instruments.load(r.instrumentId());
        LedgerTransaction replacement = validator.toEntity(r, account, instrument);
        replacement.setSource(original.getSource());
        replacement.setImportRecordId(original.getImportRecordId());
        if (replacement.getExternalReference() == null) replacement.setExternalReference(original.getExternalReference());
        replacement.setSupersedesId(original.getId());
        stamp(replacement);

        Set<PositionKey> keys = new HashSet<>();
        Optional.ofNullable(keyOf(original)).ifPresent(keys::add);
        Optional.ofNullable(keyOf(replacement)).ifPresent(keys::add);
        holdings.lock(keys);

        var before = view(original);
        original.setStatus(TransactionStatus.SUPERSEDED);
        original.setStatusReason(req.reason());
        original.setUpdatedBy(CurrentUser.idOrNull());
        repo.saveAndFlush(original);            // free the unique external reference before inserting the new version
        assertNoDuplicateExternalRef(replacement, null);
        repo.saveAndFlush(replacement);
        holdings.rebuildPositions(keys);
        snapshots.member(original.getFamilyMemberId(), original.getTradeDate());
        snapshots.member(replacement.getFamilyMemberId(), replacement.getTradeDate());
        audit.record("TRANSACTION", original.getId(), "SUPERSEDE", before, view(original), req.reason());
        audit.record("TRANSACTION", replacement.getId(), "CORRECT", before, view(replacement), req.reason());
        return view(replacement);
    }

    /** Reverses (soft-deletes) a transaction and any legs linked to it. */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public List<TransactionView> reverse(Long id, String reason) {
        LedgerTransaction t = loadActive(id);
        List<LedgerTransaction> group = new ArrayList<>();
        group.add(t);
        if (t.getLeg() == Leg.IN && t.getLinkedTransactionId() != null) {
            LedgerTransaction out = loadActive(t.getLinkedTransactionId());
            group.add(out);
            repo.findActiveLinkedTo(List.of(out.getId())).stream().filter(x -> !x.getId().equals(id)).forEach(group::add);
        } else if (t.getLeg() == Leg.OUT) {
            group.addAll(repo.findActiveLinkedTo(List.of(id)));
        }
        Set<PositionKey> keys = new HashSet<>();
        for (LedgerTransaction g : group) {
            access.assertCanEdit(g.getFamilyMemberId());
            Optional.ofNullable(keyOf(g)).ifPresent(keys::add);
        }
        holdings.lock(keys);
        List<TransactionView> result = new ArrayList<>();
        for (LedgerTransaction g : group) {
            var before = view(g);
            g.setStatus(TransactionStatus.REVERSED);
            g.setStatusReason(reason);
            g.setUpdatedBy(CurrentUser.idOrNull());
            snapshots.member(g.getFamilyMemberId(), g.getTradeDate());
            audit.record("TRANSACTION", g.getId(), "REVERSE", before, view(g), reason);
            result.add(view(g));
        }
        repo.flush();
        holdings.rebuildPositions(keys);
        return result;
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public List<TransactionView> transfer(TransferRequest r) {
        if (r.fromMemberId().equals(r.toMemberId()) && r.fromAccountId().equals(r.toAccountId())) {
            throw new BusinessRuleException("SAME_POSITION", "Source and destination are the same");
        }
        access.assertCanEdit(r.fromMemberId());
        access.assertCanEdit(r.toMemberId());
        Instrument instrument = instruments.load(r.instrumentId());
        assertOwner(accounts.load(r.fromAccountId()), r.fromMemberId());
        assertOwner(accounts.load(r.toAccountId()), r.toMemberId());

        LedgerTransaction out = linkedLeg(r.fromMemberId(), r.fromAccountId(), instrument, TransactionType.TRANSFER_OUT, Leg.OUT,
                r.tradeDate(), r.quantity(), null, r.notes());
        LedgerTransaction in = linkedLeg(r.toMemberId(), r.toAccountId(), instrument, TransactionType.TRANSFER_IN, Leg.IN,
                r.tradeDate(), r.quantity(), null, r.notes());
        return postLinked(out, in, "TRANSFER");
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public List<TransactionView> merger(MergerRequest r) {
        access.assertCanEdit(r.familyMemberId());
        assertOwner(accounts.load(r.accountId()), r.familyMemberId());
        Instrument from = instruments.load(r.fromInstrumentId());
        Instrument to = instruments.load(r.toInstrumentId());
        assertSecurity(from);
        assertSecurity(to);
        BigDecimal newQty = r.newQuantity() != null ? r.newQuantity()
                : entitlement(new PositionKey(r.familyMemberId(), r.accountId(), from.getId()), r.effectiveDate(), r.newSharesPerOldShare());
        LedgerTransaction out = linkedLeg(r.familyMemberId(), r.accountId(), from, TransactionType.MERGER, Leg.OUT, r.effectiveDate(), null, null, r.notes());
        LedgerTransaction in = linkedLeg(r.familyMemberId(), r.accountId(), to, TransactionType.MERGER, Leg.IN, r.effectiveDate(), newQty, null, r.notes());
        return postLinked(out, in, "MERGER");
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public List<TransactionView> demerger(DemergerRequest r) {
        access.assertCanEdit(r.familyMemberId());
        assertOwner(accounts.load(r.accountId()), r.familyMemberId());
        Instrument parent = instruments.load(r.parentInstrumentId());
        Instrument child = instruments.load(r.childInstrumentId());
        assertSecurity(parent);
        assertSecurity(child);
        BigDecimal childQty = r.childQuantity() != null ? r.childQuantity()
                : entitlement(new PositionKey(r.familyMemberId(), r.accountId(), parent.getId()), r.effectiveDate(), r.childSharesPerParentShare());
        LedgerTransaction out = linkedLeg(r.familyMemberId(), r.accountId(), parent, TransactionType.DEMERGER, Leg.OUT, r.effectiveDate(), null,
                r.costApportionPct(), r.notes());
        LedgerTransaction in = linkedLeg(r.familyMemberId(), r.accountId(), child, TransactionType.DEMERGER, Leg.IN, r.effectiveDate(), childQty,
                null, r.notes());
        return postLinked(out, in, "DEMERGER");
    }

    // ------------------------------------------------------------------------------------------

    private List<TransactionView> postLinked(LedgerTransaction out, LedgerTransaction in, String action) {
        Set<PositionKey> keys = Set.of(keyOf(out), keyOf(in));
        holdings.lock(keys);
        repo.saveAndFlush(out);
        in.setLinkedTransactionId(out.getId());
        repo.saveAndFlush(in);
        holdings.rebuildPositions(keys);
        snapshots.member(out.getFamilyMemberId(), out.getTradeDate());
        snapshots.member(in.getFamilyMemberId(), in.getTradeDate());
        audit.record("TRANSACTION", out.getId(), action, null, view(out), null);
        audit.record("TRANSACTION", in.getId(), action, null, view(in), null);
        return List.of(view(out), view(in));
    }

    private BigDecimal entitlement(PositionKey source, java.time.LocalDate date, BigDecimal ratio) {
        if (ratio == null) throw new BusinessRuleException("QUANTITY_OR_RATIO_REQUIRED", "Provide the new share quantity or the share ratio");
        BigDecimal held = holdings.quantityBefore(source, date);
        if (held.signum() <= 0) throw new BusinessRuleException("INSUFFICIENT_HOLDINGS", "No shares held before " + date);
        BigDecimal qty = held.multiply(ratio).setScale(0, RoundingMode.FLOOR);
        if (qty.signum() <= 0) throw new BusinessRuleException("INVALID_QUANTITY", "Ratio results in zero new shares");
        return qty;
    }

    private LedgerTransaction linkedLeg(Long memberId, Long accountId, Instrument instrument, TransactionType type, Leg leg,
                                        java.time.LocalDate date, BigDecimal qty, BigDecimal pct, String notes) {
        LedgerTransaction t = new LedgerTransaction();
        t.setFamilyMemberId(memberId);
        t.setAccountId(accountId);
        t.setInstrumentId(instrument.getId());
        t.setAssetType(instrument.getAssetType());
        t.setType(type);
        t.setLeg(leg);
        t.setTradeDate(date);
        t.setQuantity(qty == null ? null : FinancialMath.qty(qty));
        t.setCostApportionPct(pct);
        t.setCurrency(instrument.getCurrency());
        t.setGrossAmount(FinancialMath.money(BigDecimal.ZERO));
        t.setNetAmount(FinancialMath.money(BigDecimal.ZERO));
        t.setNotes(notes);
        t.setSource(TransactionSource.MANUAL);
        stamp(t);
        if (date.isAfter(java.time.LocalDate.now())) throw new BusinessRuleException("FUTURE_DATE", "Date cannot be in the future");
        return t;
    }

    private void assertOwner(InvestmentAccount a, Long memberId) {
        if (!a.isOwnedBy(memberId)) {
            throw new BusinessRuleException("MEMBER_NOT_ACCOUNT_OWNER", "Family member " + memberId + " does not own account '" + a.getName() + "'");
        }
    }

    private static void assertSecurity(Instrument i) {
        if (i.getAssetType().isMutualFund()) throw new BusinessRuleException("TYPE_NOT_ALLOWED_FOR_ASSET", "Mergers/demergers apply to listed securities");
    }

    private void assertNoDuplicateExternalRef(LedgerTransaction t, Long ignoreId) {
        if (t.getExternalReference() == null) return;
        repo.findActiveByExternalRef(t.getAccountId(), t.getSource(), t.getExternalReference())
                .filter(e -> !e.getId().equals(ignoreId))
                .ifPresent(e -> {
                    throw new ConflictException("DUPLICATE_TRANSACTION", "Transaction " + e.getId()
                            + " already has external reference '" + t.getExternalReference() + "' in this account");
                });
    }

    private void stamp(LedgerTransaction t) {
        Long uid = CurrentUser.idOrNull();
        t.setCreatedBy(uid);
        t.setUpdatedBy(uid);
    }

    private LedgerTransaction loadActive(Long id) {
        LedgerTransaction t = repo.findById(id).orElseThrow(() -> new NotFoundException("Transaction", id));
        access.assertCanView(t.getFamilyMemberId());
        if (!t.isActive()) throw new BusinessRuleException("NOT_ACTIVE", "Transaction " + id + " is " + t.getStatus() + " and cannot be changed");
        return t;
    }

    private TransactionView view(LedgerTransaction t) {
        Map<Long, Instrument> m = t.getInstrumentId() == null ? Map.of() : Map.of(t.getInstrumentId(), instruments.load(t.getInstrumentId()));
        return TransactionMapper.view(t, m);
    }
}
