package com.familywealth.insights.risk;

import com.familywealth.insights.InsightsSupport;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@RestController
@RequestMapping("/api/v1/insights/risk")
public class RiskController {
    private final RiskService service;
    private final InsightsSupport support;

    public RiskController(RiskService service, InsightsSupport support) {
        this.service = service;
        this.support = support;
    }

    @GetMapping
    public RiskService.RiskView risk(@RequestParam(required = false) List<Long> memberIds, @RequestParam(required = false) Long groupId) {
        return service.risk(support.scope(memberIds, groupId));
    }
}
