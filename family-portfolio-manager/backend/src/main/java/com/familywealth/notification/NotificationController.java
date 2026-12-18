package com.familywealth.notification;

import com.familywealth.auth.security.CurrentUser;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/v1/notifications")
@Tag(name = "Notifications", description = "Notification centre and preferences for the signed-in user")
public class NotificationController {
    private final NotificationService service;
    private final NotificationChecks checks;
    private final com.familywealth.insights.InsightAlerts insightAlerts;

    public NotificationController(NotificationService service, NotificationChecks checks, com.familywealth.insights.InsightAlerts insightAlerts) {
        this.service = service;
        this.checks = checks;
        this.insightAlerts = insightAlerts;
    }

    @Operation(summary = "Latest notifications (newest first) and the unread count; optionally one type")
    @GetMapping
    public NotificationService.Inbox inbox(@RequestParam(defaultValue = "50") int limit, @RequestParam(required = false) String type) {
        return service.inbox(CurrentUser.get().userId(), limit, type);
    }

    @PostMapping("/{id}/read")
    public ResponseEntity<Void> read(@PathVariable Long id) {
        service.markRead(CurrentUser.get().userId(), id);
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/read-all")
    public Map<String, Integer> readAll() {
        return Map.of("marked", service.markAllRead(CurrentUser.get().userId()));
    }

    @Operation(summary = "Your notification preferences per type, and which channels are available")
    @GetMapping("/settings")
    public NotificationService.Settings settings() {
        return service.settings(CurrentUser.get().userId(), CurrentUser.get().isPlatformAdmin());
    }

    @PutMapping("/settings")
    public NotificationService.Settings updateSettings(@RequestBody List<NotificationService.PreferenceUpdate> updates) {
        return service.updateSettings(CurrentUser.get().userId(), CurrentUser.get().isPlatformAdmin(), updates);
    }

    @Operation(summary = "Run the end-of-day and SIP reminder checks now (normally scheduled)")
    @PostMapping("/run-checks")
    @PreAuthorize("hasRole('PLATFORM_ADMIN')")
    public Map<String, NotificationChecks.Counts> runChecks() {
        var i = insightAlerts.run(java.time.LocalDate.now(java.time.ZoneId.of("Asia/Kolkata")));
        return Map.of("endOfDay", checks.endOfDay(), "sipReminders", checks.sipReminders(), "insights", new NotificationChecks.Counts(i.users(), i.created()));
    }
}
