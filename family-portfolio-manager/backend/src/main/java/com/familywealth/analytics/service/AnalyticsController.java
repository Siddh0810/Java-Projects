package com.familywealth.analytics.service;

import com.familywealth.family.service.AccessControlService;
import com.familywealth.family.service.FamilyMemberService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@RestController
@RequestMapping("/api/v1/analytics")
@Tag(name = "Analytics", description = "Money-weighted returns (XIRR) and benchmark comparison")
public class AnalyticsController {
    private final AnalyticsService analytics;
    private final AccessControlService access;
    private final FamilyMemberService members;

    public AnalyticsController(AnalyticsService analytics, AccessControlService access, FamilyMemberService members) {
        this.analytics = analytics;
        this.access = access;
        this.members = members;
    }

    @Operation(summary = "XIRR, money in/out and benchmark comparison for the scope; detail=true adds per-member and per-holding returns")
    @GetMapping("/returns")
    public AnalyticsService.Returns returns(@RequestParam(required = false) List<Long> memberIds, @RequestParam(required = false) Long groupId,
                                           @RequestParam(defaultValue = "false") boolean detail) {
        return analytics.returns(access.resolveScope(groupId != null ? members.groupMemberIds(groupId) : memberIds), detail);
    }
}
