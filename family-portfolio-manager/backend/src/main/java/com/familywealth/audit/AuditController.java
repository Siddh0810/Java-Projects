package com.familywealth.audit;

import com.familywealth.common.response.PageResponse;
import org.springframework.data.domain.PageRequest;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.Instant;

@RestController
@RequestMapping("/api/v1/audit-logs")
@PreAuthorize("hasRole('ADMIN')")
public class AuditController {
    private final AuditLogRepository repo;

    public AuditController(AuditLogRepository repo) { this.repo = repo; }

    public record AuditLogView(Long id, String entityType, String entityId, String action, String beforeState,
                               String afterState, String reason, Long userId, Instant createdAt) {}

    @GetMapping
    public PageResponse<AuditLogView> list(@RequestParam(required = false) String entityType,
                                           @RequestParam(required = false) String entityId,
                                           @RequestParam(defaultValue = "0") int page,
                                           @RequestParam(defaultValue = "50") int size) {
        return PageResponse.of(repo.search(com.familywealth.auth.security.CurrentUser.get().householdId(), entityType, entityId, com.familywealth.common.response.Paging.of(page, size, 200)),
                a -> new AuditLogView(a.getId(), a.getEntityType(), a.getEntityId(), a.getAction(), a.getBeforeState(),
                        a.getAfterState(), a.getReason(), a.getUserId(), a.getCreatedAt()));
    }
}
