package com.familywealth.audit;

import com.familywealth.auth.security.CurrentUser;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

/**
 * Records important changes. Runs inside the caller's transaction so the audit entry commits or
 * rolls back together with the financial change it describes.
 */
@Service
public class AuditService {
    private final AuditLogRepository repo;
    private final ObjectMapper mapper;

    public AuditService(AuditLogRepository repo, ObjectMapper mapper) {
        this.repo = repo;
        this.mapper = mapper;
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void record(String entityType, Object entityId, String action, Object before, Object after, String reason) {
        AuditLog log = new AuditLog(entityType, String.valueOf(entityId), action, json(before), json(after), reason,
                CurrentUser.idOrNull(), clientIp());
        log.setHouseholdId(CurrentUser.find().map(p -> p.householdId()).orElse(null));
        repo.save(log);
    }

    /** An entry for a household's audit log written by system code (no signed-in user), e.g. a household created by sign-up. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void recordFor(Long householdId, Long userId, String entityType, Object entityId, String action, Object after) {
        AuditLog log = new AuditLog(entityType, String.valueOf(entityId), action, null, json(after), null, userId, clientIp());
        log.setHouseholdId(householdId);
        repo.save(log);
    }

    private String json(Object o) {
        if (o == null) return null;
        try {
            return mapper.writeValueAsString(o);
        } catch (Exception e) {
            return "{\"serializationError\":\"" + e.getClass().getSimpleName() + "\"}";
        }
    }

    public static String clientIp() {
        if (RequestContextHolder.getRequestAttributes() instanceof ServletRequestAttributes attrs) {
            return attrs.getRequest().getRemoteAddr();
        }
        return null;
    }
}
