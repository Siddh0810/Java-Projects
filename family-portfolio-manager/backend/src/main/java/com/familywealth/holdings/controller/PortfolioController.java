package com.familywealth.holdings.controller;

import com.familywealth.family.service.FamilyMemberService;
import com.familywealth.holdings.dto.PortfolioDtos.*;
import com.familywealth.holdings.service.HoldingsCalculationService;
import com.familywealth.holdings.service.PortfolioValuationService;
import com.familywealth.transaction.domain.AssetType;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDate;
import java.util.Collection;
import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/v1")
public class PortfolioController {
    private final PortfolioValuationService valuation;
    private final HoldingsCalculationService calculation;
    private final FamilyMemberService members;
    private final com.familywealth.family.service.AccessControlService access;

    public PortfolioController(PortfolioValuationService valuation, HoldingsCalculationService calculation, FamilyMemberService members,
                               com.familywealth.family.service.AccessControlService access) {
        this.valuation = valuation;
        this.calculation = calculation;
        this.members = members;
        this.access = access;
    }

    /** Scope: memberIds (individual or custom set), groupId (saved group), or neither (entire visible family). */
    @GetMapping("/portfolio/summary")
    public PortfolioSummary summary(@RequestParam(required = false) List<Long> memberIds, @RequestParam(required = false) Long groupId) {
        return valuation.summary(scope(memberIds, groupId));
    }

    @GetMapping("/portfolio/holdings")
    public List<HoldingView> holdings(@RequestParam(required = false) List<Long> memberIds,
                                      @RequestParam(required = false) Long groupId,
                                      @RequestParam(required = false) Long accountId,
                                      @RequestParam(required = false) AssetType assetType,
                                      @RequestParam(defaultValue = "false") boolean includeClosed) {
        return valuation.holdings(new PortfolioValuationService.Scope(scope(memberIds, groupId), accountId, assetType, includeClosed));
    }

    @GetMapping("/portfolio/holdings/{holdingId}/lots")
    public List<LotView> lots(@PathVariable Long holdingId) { return valuation.lots(holdingId); }

    @GetMapping("/portfolio/realized")
    public List<DisposalView> realized(@RequestParam(required = false) List<Long> memberIds,
                                       @RequestParam(required = false) Long groupId,
                                       @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
                                       @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
        return valuation.realized(scope(memberIds, groupId), from, to);
    }

    /** Re-derives every holding from the ledger. */
    @PostMapping("/admin/holdings/rebuild")
    @PreAuthorize("hasRole('PLATFORM_ADMIN')")
    public Map<String, Integer> rebuild() { return Map.of("positionsRebuilt", calculation.rebuildAll()); }

    /** Compares stored holdings with a fresh ledger replay. Read-only: never adjusts anything. */
    @GetMapping("/admin/holdings/reconciliation")
    @PreAuthorize("hasRole('ADMIN')")
    public List<HoldingsCalculationService.Mismatch> reconcile() { return calculation.verify(access.visibleMemberIds()); }

    private Collection<Long> scope(List<Long> memberIds, Long groupId) {
        return groupId != null ? members.groupMemberIds(groupId) : memberIds;
    }
}
