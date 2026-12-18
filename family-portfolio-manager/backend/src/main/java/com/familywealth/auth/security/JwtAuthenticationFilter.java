package com.familywealth.auth.security;

import com.familywealth.auth.entity.User;
import com.familywealth.auth.repository.UserRepository;
import com.familywealth.auth.service.JwtService;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.time.Instant;

/**
 * Validates the bearer access token and reloads the user on every request so that disabling a
 * user, changing roles or changing the password takes effect immediately.
 */
@Component
public class JwtAuthenticationFilter extends OncePerRequestFilter {
    private final JwtService jwtService;
    private final UserRepository users;
    private final com.familywealth.household.HouseholdRepository households;

    public JwtAuthenticationFilter(JwtService jwtService, UserRepository users, com.familywealth.household.HouseholdRepository households) {
        this.jwtService = jwtService;
        this.users = users;
        this.households = households;
    }

    /** Set when the family requires two-step sign-in and this user has not set it up: only sign-in endpoints are open. */
    private static final String SETUP_REQUIRED = "fw.twoFactorSetupRequired";

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        String header = request.getHeader("Authorization");
        if (header != null && header.startsWith("Bearer ")) {
            try {
            jwtService.parse(header.substring(7)).ifPresent(claims -> {
                Long userId = Long.valueOf(claims.getSubject());
                users.findById(userId).filter(User::isEnabled).ifPresent(user -> {
                    Instant issuedAt = claims.getIssuedAt().toInstant();
                    // Tokens issued before the last password change are rejected (1s tolerance: JWT iat has second precision).
                    if (issuedAt.plusSeconds(1).isBefore(user.getPasswordChangedAt())) return;
                    var principal = new AppPrincipal(user.getId(), user.getEmail(), user.getFullName(),
                            user.getRoles(), user.getLinkedMemberId(), user.getHouseholdId());
                    var authorities = user.getRoles().stream().map(r -> new SimpleGrantedAuthority("ROLE_" + r.name())).toList();
                    var auth = new UsernamePasswordAuthenticationToken(principal, null, authorities);
                    SecurityContextHolder.getContext().setAuthentication(auth);
                    if (!user.isTwoFactorEnabled() && households.findById(user.getHouseholdId()).map(h -> h.isRequireTwoFactor()).orElse(false)) {
                        request.setAttribute(SETUP_REQUIRED, Boolean.TRUE);
                    }
                });
            });
            } catch (org.springframework.dao.DataAccessException | org.springframework.transaction.TransactionException
                     | org.hibernate.exception.JDBCConnectionException e) {
                // The user check needs the database; without it answer clearly instead of a bare 500.
                response.setStatus(503);
                response.setContentType("application/json");
                response.getWriter().write("{\"status\":503,\"code\":\"DATABASE_UNAVAILABLE\",\"message\":\"The database is not reachable right now. Please try again in a minute.\",\"path\":\"\",\"fieldErrors\":[]}");
                return;
            }
        }
        if (Boolean.TRUE.equals(request.getAttribute(SETUP_REQUIRED)) && !request.getRequestURI().startsWith("/api/v1/auth/")) {
            response.setStatus(403);
            response.setContentType("application/json");
            response.getWriter().write("{\"status\":403,\"code\":\"TWO_FACTOR_SETUP_REQUIRED\",\"message\":\"Your family requires two-step sign-in. Set it up to continue.\",\"path\":\"\",\"fieldErrors\":[]}");
            return;
        }
        chain.doFilter(request, response);
    }
}
