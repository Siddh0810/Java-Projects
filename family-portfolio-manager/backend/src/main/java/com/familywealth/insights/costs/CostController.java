package com.familywealth.insights.costs;

import com.familywealth.insights.InsightsSupport;
import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import org.springframework.http.HttpStatus;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.*;

import java.math.BigDecimal;
import java.util.List;

@RestController
@RequestMapping("/api/v1/insights/costs")
@Validated
public class CostController {
    private final CostService service;
    private final InsightsSupport support;

    public CostController(CostService service, InsightsSupport support) {
        this.service = service;
        this.support = support;
    }

    @GetMapping
    public CostService.CostView costs(@RequestParam(required = false) List<Long> memberIds, @RequestParam(required = false) Long groupId,
                                      @RequestParam(required = false) @DecimalMin("0") @DecimalMax("30") BigDecimal returnPct) {
        return service.costs(support.scope(memberIds, groupId), returnPct);
    }

    @PutMapping("/{instrumentId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void set(@PathVariable Long instrumentId, @Valid @RequestBody CostService.CostRequest req) { service.setCost(instrumentId, req); }

    @DeleteMapping("/{instrumentId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void clear(@PathVariable Long instrumentId) { service.clearCost(instrumentId); }
}
