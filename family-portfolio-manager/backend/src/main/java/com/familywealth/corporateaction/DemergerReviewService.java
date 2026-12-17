package com.familywealth.corporateaction;

import com.familywealth.account.InvestmentAccount;
import com.familywealth.account.InvestmentAccountRepository;
import com.familywealth.audit.AuditService;
import com.familywealth.common.exception.BusinessRuleException;
import com.familywealth.common.money.FinancialMath;
import com.familywealth.family.entity.FamilyMember;
import com.familywealth.family.repository.FamilyMemberRepository;
import com.familywealth.family.service.AccessControlService;
import com.familywealth.holdings.engine.PositionState;
import com.familywealth.holdings.service.HoldingsCalculationService;
import com.familywealth.holdings.service.PositionKey;
import com.familywealth.importer.report.GrowwPnlAdapter;
import com.familywealth.instrument.Instrument;
import com.familywealth.instrument.InstrumentRepository;
import com.familywealth.marketdata.MarketPriceRepository;
import com.familywealth.transaction.domain.TransactionEffect;
import com.familywealth.transaction.domain.TransactionType;
import com.familywealth.transaction.dto.TransactionDtos.CorrectionRequest;
import com.familywealth.transaction.dto.TransactionDtos.DemergerRequest;
import com.familywealth.transaction.dto.TransactionDtos.TransactionRequest;
import com.familywealth.transaction.entity.LedgerTransaction;
import com.familywealth.transaction.repository.LedgerTransactionRepository;
import com.familywealth.transaction.service.TransactionProcessingService;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.*;
import java.util.stream.Collectors;

/**
 * Turns demerger shares that were imported as placeholder purchases (broker reports date them with
 * the parent's purchase and an apportioned cost) into a properly recorded demerger:
 * <ol>
 *   <li>the parent's purchases on those dates are corrected back to their full cost (the parent cost
 *       the broker reduced plus the cost it moved to the new shares);</li>
 *   <li>a demerger is recorded on the date the user gives, moving the same cost to the new company's
 *       shares, which keep the original purchase dates;</li>
 *   <li>the placeholder purchases are reversed.</li>
 * </ol>
 * Everything goes through {@link TransactionProcessingService} (validated, audited, originals kept)
 * in one database transaction. A preview runs the same steps and rolls them back.
 */
@Service
public class DemergerReviewService {
    private static final String MARKER = GrowwPnlAdapter.DEMERGER_PLACEHOLDER_NOTE;

    private final LedgerTransactionRepository ledger;
    private final TransactionProcessingService processing;
    private final HoldingsCalculationService holdings;
    private final AccessControlService access;
    private final InstrumentRepository instruments;
    private final InvestmentAccountRepository accounts;
    private final FamilyMemberRepository members;
    private final MarketPriceRepository prices;
    private final AuditService audit;
    private final TransactionTemplate tx;

    public DemergerReviewService(LedgerTransactionRepository ledger, TransactionProcessingService processing, HoldingsCalculationService holdings,
                                 AccessControlService access, InstrumentRepository instruments, InvestmentAccountRepository accounts,
                                 FamilyMemberRepository members, MarketPriceRepository prices, AuditService audit, PlatformTransactionManager txManager) {
        this.ledger = ledger;
        this.processing = processing;
        this.holdings = holdings;
        this.access = access;
        this.instruments = instruments;
        this.accounts = accounts;
        this.members = members;
        this.prices = prices;
        this.audit = audit;
        this.tx = new TransactionTemplate(txManager);
    }

    // ================================================================== detection

    public record Option(Long instrumentId, String label) {}

    public record Child(Long instrumentId, String label, BigDecimal quantity, BigDecimal cost, List<LocalDate> purchaseDates,
                       LocalDate firstPriceDate) {}

    /** One parent's demerger(s) to record; {@code parentOptions} lists every plausible parent when more than one fits. */
    public record Candidate(Long familyMemberId, String memberName, Long accountId, String accountName,
                            Long suggestedParentId, List<Option> parentOptions, List<Child> children) {}

    /** A purchase dated this long before the security's first trading day cannot be a market purchase. */
    private static final int PRE_LISTING_DAYS = 10;

    /**
     * Holdings with purchases that look like demerger shares: labelled so by the import, or dated well
     * before the security ever traded (needs price history). The parent is the holding bought on the
     * same dates that was already trading then.
     */
    public List<Candidate> candidates() {
        return tx.execute(s -> {
            Set<Long> editable = access.editableMemberIds();
            Map<Long, Optional<LocalDate>> firstPrice = new HashMap<>();
            java.util.function.Function<Long, LocalDate> listed = id -> firstPrice.computeIfAbsent(id, k -> Optional.ofNullable(prices.findFirstPriceDate(k))).orElse(null);

            Map<List<Long>, List<LedgerTransaction>> byChild = new LinkedHashMap<>();
            List<List<Long>> positions = new ArrayList<>();
            for (Object[] row : ledger.findAllActivePositionKeys()) {
                Long m = (Long) row[0], a = (Long) row[1], inst = (Long) row[2];
                if (!editable.contains(m)) continue;
                positions.add(List.of(m, a, inst));
                LocalDate first = listed.apply(inst);
                List<LedgerTransaction> ph = ledger.findActiveForPosition(m, a, inst).stream()
                        .filter(t -> t.getType() == TransactionType.BUY)
                        .filter(t -> isLabelled(t) || (first != null && t.getTradeDate().isBefore(first.minusDays(PRE_LISTING_DAYS))))
                        .toList();
                if (!ph.isEmpty()) byChild.put(List.of(m, a, inst), ph);
            }
            Map<List<Long>, Candidate> events = new LinkedHashMap<>();
            for (var e : byChild.entrySet()) {
                Long member = e.getKey().get(0), account = e.getKey().get(1), child = e.getKey().get(2);
                Set<LocalDate> dates = e.getValue().stream().map(LedgerTransaction::getTradeDate).collect(Collectors.toCollection(TreeSet::new));
                LocalDate earliest = ((TreeSet<LocalDate>) dates).first();
                List<Option> parents = new ArrayList<>();
                for (List<Long> p : positions) {
                    if (!p.get(0).equals(member) || !p.get(1).equals(account) || p.get(2).equals(child) || byChild.containsKey(p)) continue;
                    LocalDate parentListed = listed.apply(p.get(2));
                    if (parentListed != null && parentListed.isAfter(earliest)) continue;   // was not trading then either
                    Set<LocalDate> acquired = ledger.findActiveForPosition(member, account, p.get(2)).stream()
                            .filter(t -> t.getType().effect() == TransactionEffect.ACQUIRE).map(LedgerTransaction::getTradeDate).collect(Collectors.toSet());
                    if (acquired.containsAll(dates)) parents.add(new Option(p.get(2), label(p.get(2))));
                }
                Long suggested = parents.size() == 1 ? parents.getFirst().instrumentId() : sameFirstWord(child, parents);
                BigDecimal qty = e.getValue().stream().map(LedgerTransaction::getQuantity).reduce(BigDecimal.ZERO, BigDecimal::add);
                BigDecimal cost = e.getValue().stream().map(LedgerTransaction::getNetAmount).reduce(BigDecimal.ZERO, BigDecimal::add);
                Child c = new Child(child, label(child), qty, cost, List.copyOf(dates), listed.apply(child));
                // children with the same suggested parent are one event (e.g. one company demerging into several)
                List<Long> eventKey = Arrays.asList(member, account, suggested == null ? -child : suggested);
                Candidate existing = events.get(eventKey);
                if (existing == null) {
                    events.put(eventKey, new Candidate(member, memberName(member), account, accountName(account), suggested, parents, new ArrayList<>(List.of(c))));
                } else {
                    existing.children().add(c);
                }
            }
            return List.copyOf(events.values());
        });
    }

    // ================================================================== restatement

    public record Request(Long familyMemberId, Long accountId, Long parentInstrumentId, List<Long> childInstrumentIds, LocalDate demergerDate) {}

    public record ChildResult(Long instrumentId, String label, BigDecimal quantity, BigDecimal placeholderCost, BigDecimal costAfter,
                              BigDecimal costApportionPct, int placeholdersReversed) {}

    public record Result(boolean preview, String parentLabel, int parentPurchasesCorrected, BigDecimal costAddedToParent,
                         BigDecimal parentCostOnDemergerDateBefore, BigDecimal parentCostAfter, List<ChildResult> children, List<String> notes) {}

    /** Runs the restatement; with {@code preview} the same steps run and are rolled back. */
    public Result restate(Request req, boolean preview) {
        return tx.execute(status -> {
            Result r = doRestate(req, preview);
            if (preview) status.setRollbackOnly();
            return r;
        });
    }

    private Result doRestate(Request req, boolean preview) {
        Long member = req.familyMemberId(), account = req.accountId(), parent = req.parentInstrumentId();
        LocalDate exDate = req.demergerDate();
        if (member == null || account == null || parent == null || exDate == null || req.childInstrumentIds() == null || req.childInstrumentIds().isEmpty()) {
            throw new BusinessRuleException("INCOMPLETE", "Choose the parent, the new companies and the demerger date");
        }
        access.assertCanEdit(member);
        if (exDate.isAfter(LocalDate.now())) throw new BusinessRuleException("FUTURE_DATE", "The demerger date cannot be in the future");
        List<Long> childIds = req.childInstrumentIds().stream().distinct().toList();
        if (childIds.contains(parent)) throw new BusinessRuleException("SAME_INSTRUMENT", "The parent cannot also be one of the new companies");
        Long household = com.familywealth.auth.security.CurrentUser.get().householdId();
        Instrument parentInstrument = instruments.findVisible(parent, household).orElseThrow(() -> new BusinessRuleException("NOT_FOUND", "Parent instrument not found"));
        for (Long c : childIds) instruments.findVisible(c, household).orElseThrow(() -> new BusinessRuleException("NOT_FOUND", "New company instrument not found"));
        if (parentInstrument.getAssetType().isMutualFund()) throw new BusinessRuleException("TYPE_NOT_ALLOWED_FOR_ASSET", "Demergers apply to listed securities");

        // ---- the placeholder purchases, per new company
        Map<Long, List<LedgerTransaction>> placeholders = new LinkedHashMap<>();
        Map<LocalDate, BigDecimal> costByDate = new TreeMap<>();
        for (Long child : childIds) {
            List<LedgerTransaction> list = ledger.findActiveForPosition(member, account, child);
            List<LedgerTransaction> before = list.stream().filter(t -> t.getTradeDate().isBefore(exDate)).toList();
            List<LedgerTransaction> ph = before.stream().filter(t -> t.getType() == TransactionType.BUY).toList();
            if (ph.isEmpty()) {
                throw new BusinessRuleException("NO_PLACEHOLDERS", label(child) + " has no purchases dated before " + exDate
                        + ". The demerger date must be after the purchase dates the shares were imported with.");
            }
            if (ph.size() != before.size()) {
                throw new BusinessRuleException("OTHER_TRANSACTIONS", label(child) + " has transactions other than purchases before " + exDate
                        + ", which a demerger on that date cannot explain. Check the date.");
            }
            if (list.stream().anyMatch(t -> isLabelled(t) && !t.getTradeDate().isBefore(exDate))) {
                throw new BusinessRuleException("PLACEHOLDER_AFTER_DATE", label(child) + " has imported demerger shares dated on or after " + exDate
                        + ". The demerger date must be after every original purchase.");
            }
            placeholders.put(child, ph);
            ph.forEach(t -> costByDate.merge(t.getTradeDate(), t.getNetAmount(), BigDecimal::add));
        }

        // ---- 1. parent purchases back to full cost
        List<LedgerTransaction> parentTxns = ledger.findActiveForPosition(member, account, parent);
        String reason = "Demerger of " + parentInstrument.getName() + " on " + exDate + ": restated from imported placeholder lots";
        int corrected = 0;
        BigDecimal added = BigDecimal.ZERO;
        for (var e : costByDate.entrySet()) {
            List<LedgerTransaction> buys = parentTxns.stream()
                    .filter(t -> t.getTradeDate().equals(e.getKey()) && t.getType().effect() == TransactionEffect.ACQUIRE).toList();
            if (buys.isEmpty()) {
                throw new BusinessRuleException("NO_PARENT_PURCHASE", parentInstrument.getName() + " has no purchase on " + e.getKey()
                        + ", where the new shares are dated. Is it the right parent company?");
            }
            BigDecimal totalQty = buys.stream().map(LedgerTransaction::getQuantity).reduce(BigDecimal.ZERO, BigDecimal::add);
            BigDecimal remaining = e.getValue();
            for (int i = 0; i < buys.size(); i++) {
                LedgerTransaction b = buys.get(i);
                BigDecimal share = i == buys.size() - 1 ? remaining
                        : FinancialMath.money(e.getValue().multiply(b.getQuantity()).divide(totalQty, 10, RoundingMode.HALF_EVEN));
                remaining = remaining.subtract(share);
                processing.correct(b.getId(), new CorrectionRequest(new TransactionRequest(b.getFamilyMemberId(), b.getAccountId(), b.getInstrumentId(),
                        b.getType(), b.getTradeDate(), b.getSettlementDate(), b.getQuantity(), null, b.getGrossAmount().add(share), b.getCharges(),
                        b.getTaxes(), b.getCurrency(), b.getFxRate(), null, null, b.getExternalReference(), b.getNotes()), reason));
                corrected++;
            }
            added = added.add(e.getValue());
        }

        // ---- 2. the demerger(s), each moving its share of the parent's cost on the demerger date
        PositionKey parentKey = new PositionKey(member, account, parent);
        BigDecimal parentCostAtDate = holdings.stateBefore(parentKey, exDate).costBasis();
        BigDecimal remainingCost = parentCostAtDate;
        Map<Long, BigDecimal> pctByChild = new LinkedHashMap<>();
        for (Long child : childIds) {
            BigDecimal childCost = placeholders.get(child).stream().map(LedgerTransaction::getNetAmount).reduce(BigDecimal.ZERO, BigDecimal::add);
            BigDecimal childQty = placeholders.get(child).stream().map(LedgerTransaction::getQuantity).reduce(BigDecimal.ZERO, BigDecimal::add);
            if (remainingCost.signum() <= 0 || childCost.compareTo(remainingCost) >= 0) {
                throw new BusinessRuleException("COST_EXCEEDS_PARENT", "The new shares of " + label(child) + " cost more than " + parentInstrument.getName()
                        + " held on " + exDate + ". Check the parent and the date (the parent must still be held on the demerger date).");
            }
            BigDecimal pct = childCost.divide(remainingCost, 10, RoundingMode.HALF_EVEN);
            processing.demerger(new DemergerRequest(member, account, parent, child, exDate, pct, childQty, null,
                    "Demerger restated from imported lots (" + childQty.stripTrailingZeros().toPlainString() + " shares, cost "
                            + childCost.toPlainString() + ")"));
            pctByChild.put(child, pct);
            remainingCost = remainingCost.subtract(childCost);
        }

        // ---- 3. placeholders out
        List<ChildResult> out = new ArrayList<>();
        for (Long child : childIds) {
            List<LedgerTransaction> ph = placeholders.get(child);
            for (LedgerTransaction t : ph) processing.reverse(t.getId(), reason);
            PositionState after = holdings.replayOnly(new PositionKey(member, account, child));
            out.add(new ChildResult(child, label(child), ph.stream().map(LedgerTransaction::getQuantity).reduce(BigDecimal.ZERO, BigDecimal::add),
                    ph.stream().map(LedgerTransaction::getNetAmount).reduce(BigDecimal.ZERO, BigDecimal::add),
                    FinancialMath.money(after.costBasis().add(disposedCost(after))), pctByChild.get(child), ph.size()));
        }
        PositionState parentAfter = holdings.replayOnly(parentKey);
        List<String> notes = new ArrayList<>();
        notes.add("Parent purchases are corrected (the originals stay in each transaction's history), the demerger is recorded on " + exDate
                + " and the imported placeholder purchases are reversed.");
        for (ChildResult c : out) {
            if (c.costAfter().subtract(c.placeholderCost()).abs().compareTo(BigDecimal.ONE) > 0) {
                notes.add(c.label() + ": cost after the demerger differs from the imported cost by "
                        + c.costAfter().subtract(c.placeholderCost()).toPlainString() + " (rounding across lots, or lots sold before the date).");
            }
        }
        if (!preview) {
            audit.record("CORPORATE_ACTION", parent, "DEMERGER_RESTATED", null,
                    Map.of("member", member, "account", account, "date", exDate.toString(), "children", childIds, "costAdded", added), reason);
        }
        return new Result(preview, label(parent), corrected, added, parentCostAtDate, FinancialMath.money(parentAfter.costBasis()), out, notes);
    }

    /** Cost of shares of the new company sold since (it is part of the cost the demerger carried). */
    private static BigDecimal disposedCost(PositionState s) {
        return s.disposals().stream().map(d -> d.cost()).reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    /** Tie-break between several possible parents: the one whose name starts like the new company's ("Tata Motors ..."). */
    private Long sameFirstWord(Long child, List<Option> parents) {
        String c = firstWord(instruments.findById(child).map(Instrument::getName).orElse(""));
        if (c.length() < 3) return null;
        List<Option> same = parents.stream()
                .filter(o -> firstWord(instruments.findById(o.instrumentId()).map(Instrument::getName).orElse("")).equals(c)).toList();
        return same.size() == 1 ? same.getFirst().instrumentId() : null;
    }

    private static String firstWord(String name) {
        String[] w = name.strip().toLowerCase(Locale.ROOT).split("[^a-z0-9]+");
        return w.length == 0 ? "" : w[0];
    }

    private static boolean isLabelled(LedgerTransaction t) {
        return t.getType() == TransactionType.BUY && t.getNotes() != null && t.getNotes().startsWith(MARKER);
    }

    private String label(Long instrumentId) {
        return instruments.findById(instrumentId).map(i -> i.getSymbol() != null ? i.getSymbol() + " – " + i.getName() : i.getName()).orElse("#" + instrumentId);
    }

    private String memberName(Long id) {
        return members.findById(id).map(FamilyMember::getFullName).orElse("#" + id);
    }

    private String accountName(Long id) {
        return accounts.findById(id).map(InvestmentAccount::getName).orElse("#" + id);
    }
}
