package com.familywealth.topup;

import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

/** Lumpsum Check: index-fund top-up signals. Each user sees and changes only their own rules. */
@RestController
@RequestMapping("/api/v1/topup")
public class TopupController {
    private final TopupService service;

    public TopupController(TopupService service) { this.service = service; }

    @GetMapping
    public TopupService.Overview overview() { return service.overview(); }

    @PostMapping("/rules")
    @ResponseStatus(HttpStatus.CREATED)
    public TopupService.SignalView create(@Valid @RequestBody TopupService.RuleRequest req) { return service.create(req); }

    @PutMapping("/rules/{id}")
    public TopupService.SignalView update(@PathVariable Long id, @Valid @RequestBody TopupService.RuleRequest req) { return service.update(id, req); }

    @DeleteMapping("/rules/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(@PathVariable Long id) { service.delete(id); }

    /** Runs the midday check now (normally automatic at 12:00 on weekdays). */
    @PostMapping("/check")
    @PreAuthorize("hasRole('PLATFORM_ADMIN')")
    public TopupService.CheckResult check() { return service.checkAll(); }
}
