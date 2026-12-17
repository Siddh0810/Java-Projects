package com.familywealth.auth.service;

import com.familywealth.auth.entity.User;
import com.familywealth.config.AppProperties;
import io.jsonwebtoken.Claims;
import io.jsonwebtoken.JwtException;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.io.Decoders;
import io.jsonwebtoken.security.Keys;
import org.springframework.stereotype.Service;

import javax.crypto.SecretKey;
import java.time.Instant;
import java.util.Date;
import java.util.Optional;

@Service
public class JwtService {
    private static final String ISSUER = "family-wealth";
    private final SecretKey key;
    private final AppProperties props;

    /** Secrets that were once published (the old dev default): anyone could forge tokens signed with them. */
    private static final java.util.Set<String> PUBLISHED = java.util.Set.of(
            "ZGV2LW9ubHktc2VjcmV0LWNoYW5nZS1tZS1mYW1pbHktd2VhbHRoLW1hbmFnZXItMjU2Yml0cw==");

    public JwtService(AppProperties props, org.springframework.core.env.Environment env) {
        this.props = props;
        String secret = props.security().jwtSecret();
        if (secret != null && PUBLISHED.contains(secret.strip())) {
            throw new IllegalStateException("JWT_SECRET is a value published in the source code. Generate your own: openssl rand -base64 48");
        }
        if (secret == null || secret.isBlank()) {
            if (env.acceptsProfiles(org.springframework.core.env.Profiles.of("dev")) && !env.acceptsProfiles(org.springframework.core.env.Profiles.of("prod"))) {
                byte[] random = new byte[48];
                new java.security.SecureRandom().nextBytes(random);
                org.slf4j.LoggerFactory.getLogger(JwtService.class)
                        .warn("JWT_SECRET is not set: using a random key for this run (development only; sign-ins end when the app restarts)");
                this.key = Keys.hmacShaKeyFor(random);
                return;
            }
            throw new IllegalStateException("JWT_SECRET is not configured. Provide a base64-encoded secret of at least 32 bytes.");
        }
        byte[] bytes = Decoders.BASE64.decode(secret);
        if (bytes.length < 32) throw new IllegalStateException("JWT_SECRET must decode to at least 32 bytes (256 bits)");
        this.key = Keys.hmacShaKeyFor(bytes);
    }

    public String issueAccessToken(User user) {
        Instant now = Instant.now();
        return Jwts.builder()
                .issuer(ISSUER)
                .subject(String.valueOf(user.getId()))
                .issuedAt(Date.from(now))
                .expiration(Date.from(now.plus(props.security().accessTokenTtl())))
                .claim("roles", user.getRoles().stream().map(Enum::name).toList())
                .signWith(key)
                .compact();
    }

    public Optional<Claims> parse(String token) {
        try {
            return Optional.of(Jwts.parser().verifyWith(key).requireIssuer(ISSUER).build().parseSignedClaims(token).getPayload());
        } catch (JwtException | IllegalArgumentException e) {
            return Optional.empty();
        }
    }

    public long accessTokenTtlSeconds() {
        return props.security().accessTokenTtl().toSeconds();
    }
}
