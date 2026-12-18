package com.familywealth.insights.planners;

import com.familywealth.insights.InsightsSupport;
import com.familywealth.insights.allocation.AllocationMath.AssetClass;
import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.*;

import java.math.BigDecimal;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

/** Planners: what if markets fall, loan prepayment, retirement. */
@RestController
@RequestMapping("/api/v1/planners")
@Validated
public class PlannerController {
    private final PlannerService service;
    private final InsightsSupport support;

    public PlannerController(PlannerService service, InsightsSupport support) {
        this.service = service;
        this.support = support;
    }

    /** Falls in % per asset type (negative = a rise), e.g. ?equity=20&gold=-5. */
    @GetMapping("/what-if")
    public PlannerService.WhatIf whatIf(@RequestParam(required = false) List<Long> memberIds, @RequestParam(required = false) Long groupId,
                                        @RequestParam(defaultValue = "0") @DecimalMin("-100") @DecimalMax("100") BigDecimal equity,
                                        @RequestParam(defaultValue = "0") @DecimalMin("-100") @DecimalMax("100") BigDecimal debt,
                                        @RequestParam(defaultValue = "0") @DecimalMin("-100") @DecimalMax("100") BigDecimal hybrid,
                                        @RequestParam(defaultValue = "0") @DecimalMin("-100") @DecimalMax("100") BigDecimal gold,
                                        @RequestParam(defaultValue = "0") @DecimalMin("-100") @DecimalMax("100") BigDecimal realEstate,
                                        @RequestParam(defaultValue = "0") @DecimalMin("-100") @DecimalMax("100") BigDecimal cash,
                                        @RequestParam(defaultValue = "0") @DecimalMin("-100") @DecimalMax("100") BigDecimal other) {
        Map<AssetClass, BigDecimal> falls = new EnumMap<>(AssetClass.class);
        falls.put(AssetClass.EQUITY, equity); falls.put(AssetClass.DEBT, debt); falls.put(AssetClass.HYBRID, hybrid); falls.put(AssetClass.GOLD, gold);
        falls.put(AssetClass.REAL_ESTATE, realEstate); falls.put(AssetClass.CASH, cash); falls.put(AssetClass.OTHER, other);
        return service.whatIf(support.scope(memberIds, groupId), falls);
    }

    @GetMapping("/loans")
    public List<PlannerService.LoanItem> loans(@RequestParam(required = false) List<Long> memberIds, @RequestParam(required = false) Long groupId) {
        return service.loans(support.scope(memberIds, groupId));
    }

    @PostMapping("/loan")
    public PlannerService.LoanPlan loan(@Valid @RequestBody PlannerService.LoanRequest r) { return service.loan(r); }

    @GetMapping("/retirement/start")
    public PlannerService.RetirementStart retirementStart(@RequestParam(required = false) List<Long> memberIds, @RequestParam(required = false) Long groupId) {
        return service.retirementStart(support.scope(memberIds, groupId));
    }

    @PostMapping("/retirement")
    public PlannerService.RetirementPlan retirement(@Valid @RequestBody PlannerService.RetirementRequest r) { return service.retirement(r); }
}
