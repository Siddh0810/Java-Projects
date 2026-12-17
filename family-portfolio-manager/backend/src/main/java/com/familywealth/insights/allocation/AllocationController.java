package com.familywealth.insights.allocation;

import com.familywealth.insights.InsightsSupport;
import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMin;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.*;

import java.math.BigDecimal;
import java.util.List;

@RestController
@RequestMapping("/api/v1/insights/allocation")
@Validated
public class AllocationController {
    private final AllocationService service;
    private final InsightsSupport support;

    public AllocationController(AllocationService service, InsightsSupport support) {
        this.service = service;
        this.support = support;
    }

    @GetMapping
    public AllocationService.AllocationView allocation(@RequestParam(required = false) List<Long> memberIds, @RequestParam(required = false) Long groupId,
                                                       @RequestParam(required = false) @DecimalMin("0") BigDecimal newMoney) {
        return service.allocation(support.scope(memberIds, groupId), newMoney);
    }

    @PutMapping("/targets")
    public List<AllocationMath.Target> setTargets(@Valid @RequestBody AllocationService.TargetsRequest req) { return service.setTargets(req); }
}
