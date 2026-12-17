package com.familywealth.household;

import com.familywealth.audit.AuditService;
import com.familywealth.auth.repository.UserRepository;
import com.familywealth.auth.security.CurrentUser;
import com.familywealth.auth.service.TokenHasher;
import com.familywealth.common.exception.NotFoundException;
import com.familywealth.family.repository.FamilyMemberRepository;
import com.familywealth.family.service.AccessControlService;
import com.familywealth.household.HouseholdDtos.*;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.Map;
import java.util.Optional;

/** A family's own space: creating it at sign-up, and what its administrator can see and change. */
@Service
public class HouseholdService {
    public static final String DEFAULT_NAME = "My Family";
    private final HouseholdRepository households;
    private final HouseholdInviteRepository invites;
    private final FamilyMemberRepository members;
    private final UserRepository users;
    private final AccessControlService access;
    private final AuditService audit;
    private final org.springframework.jdbc.core.JdbcTemplate jdbc;

    public HouseholdService(HouseholdRepository households, HouseholdInviteRepository invites, FamilyMemberRepository members,
                            UserRepository users, AccessControlService access, AuditService audit, org.springframework.jdbc.core.JdbcTemplate jdbc) {
        this.jdbc = jdbc;
        this.households = households;
        this.invites = invites;
        this.members = members;
        this.users = users;
        this.access = access;
        this.audit = audit;
    }

    /** Creates a new, empty household; called while registering its first administrator. */
    @Transactional(propagation = org.springframework.transaction.annotation.Propagation.MANDATORY)
    public Household create(String name, Instant termsAcceptedAt) {
        String n = name == null || name.isBlank() ? DEFAULT_NAME : name.strip();
        return households.save(new Household(n.length() > 100 ? n.substring(0, 100) : n, termsAcceptedAt));
    }

    /**
     * Sign-ups run one at a time (a transaction-scoped database lock), so two people registering at the same moment
     * cannot both become the first account, and an invite cannot be used twice.
     */
    @Transactional(propagation = org.springframework.transaction.annotation.Propagation.MANDATORY)
    public void serializeSignups() {
        jdbc.query("select pg_advisory_xact_lock(724501)", rs -> null);
    }

    /** As {@link #usableInvite}, but locks the invite row for the rest of the sign-up. */
    @Transactional(propagation = org.springframework.transaction.annotation.Propagation.MANDATORY)
    public Optional<HouseholdInvite> lockUsableInvite(String rawToken) {
        if (rawToken == null || rawToken.isBlank()) return Optional.empty();
        return invites.findForUpdate(TokenHasher.sha256(rawToken.strip())).filter(i -> i.usable(Instant.now()));
    }

    /** The invite behind a raw token, if it can still be used. */
    @Transactional(readOnly = true)
    public Optional<HouseholdInvite> usableInvite(String rawToken) {
        if (rawToken == null || rawToken.isBlank()) return Optional.empty();
        return invites.findByTokenHash(TokenHasher.sha256(rawToken.strip())).filter(i -> i.usable(Instant.now()));
    }

    @Transactional(readOnly = true)
    public InviteCheck check(String rawToken) {
        return usableInvite(rawToken).map(i -> new InviteCheck(true, i.getExpiresAt())).orElse(new InviteCheck(false, null));
    }

    @Transactional(readOnly = true)
    public HouseholdView current() {
        Long id = access.householdId();
        Household h = households.findById(id).orElseThrow(() -> new NotFoundException("Household", id));
        return new HouseholdView(h.getId(), h.getName(), h.getCreatedAt(),
                members.findByHouseholdIdAndDeletedAtIsNullOrderByIdAsc(id).size(), users.countByHouseholdId(id));
    }

    @Transactional
    public HouseholdView rename(RenameRequest req) {
        access.assertAdmin();
        Household h = households.findById(access.householdId()).orElseThrow(() -> new NotFoundException("Household", access.householdId()));
        String before = h.getName();
        h.setName(req.name().strip());
        audit.record("HOUSEHOLD", h.getId(), "RENAME", Map.of("name", before), Map.of("name", h.getName()), null);
        return current();
    }

    static Long me() { return CurrentUser.get().userId(); }
}
