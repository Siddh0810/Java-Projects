package com.familywealth.insights.tax;

import com.familywealth.insights.InsightsSupport;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDate;
import java.util.List;

/** Tax harvesting suggestions for the current financial year. Estimates, not tax advice. */
@RestController
@RequestMapping("/api/v1/insights/tax")
public class TaxHarvestController {
    private final TaxHarvestService service;
    private final InsightsSupport support;

    public TaxHarvestController(TaxHarvestService service, InsightsSupport support) {
        this.service = service;
        this.support = support;
    }

    @GetMapping
    public TaxHarvestService.TaxView harvest(@RequestParam(required = false) List<Long> memberIds, @RequestParam(required = false) Long groupId) {
        return service.harvest(support.scope(memberIds, groupId), LocalDate.now());
    }
}
