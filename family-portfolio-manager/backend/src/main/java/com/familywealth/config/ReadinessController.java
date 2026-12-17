package com.familywealth.config;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/admin/readiness")
@Tag(name = "Readiness", description = "Production readiness checks for administrators")
public class ReadinessController {
    private final ReadinessService readiness;

    public ReadinessController(ReadinessService readiness) {
        this.readiness = readiness;
    }

    @Operation(summary = "What is set up, what is missing, and what is risky for a real deployment")
    @GetMapping
    @PreAuthorize("hasRole('PLATFORM_ADMIN')")
    public ReadinessService.Report check() { return readiness.check(); }
}
