package com.familywealth.insights.summary;

import com.familywealth.family.service.AccessControlService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDate;

/** A preview of this month's family summary for the signed-in user (the same text that is sent on the 1st). */
@RestController
public class MonthlySummaryController {
    private final MonthlySummaryService service;
    private final AccessControlService access;

    public MonthlySummaryController(MonthlySummaryService service, AccessControlService access) {
        this.service = service;
        this.access = access;
    }

    @GetMapping("/api/v1/insights/monthly-summary")
    public MonthlySummaryService.Summary preview() {
        return service.summary(access.visibleMemberIds(), LocalDate.now());
    }
}
