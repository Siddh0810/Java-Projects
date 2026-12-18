package com.familywealth.auth.security;

import com.familywealth.auth.entity.User;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.function.Supplier;

/**
 * Runs background work (scheduled summaries and alerts) as one user, inside a transaction, so everything it reads is
 * limited to what that user may see, exactly as when they use the app. The previous security context is restored after.
 */
public final class RunAsUser {
    private RunAsUser() {}

    public static <T> T run(User u, TransactionTemplate tx, Supplier<T> work) {
        var principal = new AppPrincipal(u.getId(), u.getEmail(), u.getFullName(), u.getRoles(), u.getLinkedMemberId(), u.getHouseholdId());
        var auth = new UsernamePasswordAuthenticationToken(principal, null,
                u.getRoles().stream().map(r -> new SimpleGrantedAuthority("ROLE_" + r.name())).toList());
        var before = SecurityContextHolder.getContext().getAuthentication();
        SecurityContextHolder.getContext().setAuthentication(auth);
        try {
            return tx.execute(s -> work.get());
        } finally {
            SecurityContextHolder.getContext().setAuthentication(before);
        }
    }
}
