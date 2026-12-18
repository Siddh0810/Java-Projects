package com.familywealth.auth;

import com.familywealth.auth.twofactor.Totp;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;

import static org.assertj.core.api.Assertions.assertThat;

class TotpTest {
    /** RFC 6238 appendix B, SHA1 secret; the RFC prints 8 digits, authenticator apps show the last 6. */
    static final byte[] RFC_SECRET = "12345678901234567890".getBytes(StandardCharsets.US_ASCII);

    @Test
    void matchesTheRfcTestVectors() {
        assertThat(Totp.code(RFC_SECRET, Totp.step(59))).isEqualTo("287082");
        assertThat(Totp.code(RFC_SECRET, Totp.step(1111111109))).isEqualTo("081804");
        assertThat(Totp.code(RFC_SECRET, Totp.step(1111111111))).isEqualTo("050471");
        assertThat(Totp.code(RFC_SECRET, Totp.step(1234567890))).isEqualTo("005924");
        assertThat(Totp.code(RFC_SECRET, Totp.step(2000000000))).isEqualTo("279037");
        assertThat(Totp.code(RFC_SECRET, Totp.step(20000000000L))).isEqualTo("353130");
    }

    @Test
    void base32RoundTripsAndMatchesTheRfc4648Encoding() {
        assertThat(Totp.base32(RFC_SECRET)).isEqualTo("GEZDGNBVGY3TQOJQGEZDGNBVGY3TQOJQ");
        assertThat(Totp.fromBase32("gezd gnbv-gy3t qojq gezd gnbv gy3t qojq")).isEqualTo(RFC_SECRET);
        byte[] s = Totp.newSecret();
        assertThat(Totp.fromBase32(Totp.base32(s))).isEqualTo(s);
        assertThat(s).hasSize(20);
    }

    @Test
    void acceptsOneStepEitherSideOnlyAndRejectsJunk() {
        long now = Totp.step(1_700_000_000L);
        assertThat(Totp.matchingStep(RFC_SECRET, Totp.code(RFC_SECRET, now), now)).isEqualTo(now);
        assertThat(Totp.matchingStep(RFC_SECRET, Totp.code(RFC_SECRET, now - 1), now)).isEqualTo(now - 1);
        assertThat(Totp.matchingStep(RFC_SECRET, Totp.code(RFC_SECRET, now + 1), now)).isEqualTo(now + 1);
        assertThat(Totp.matchingStep(RFC_SECRET, Totp.code(RFC_SECRET, now - 2), now)).isEqualTo(-1);
        assertThat(Totp.matchingStep(RFC_SECRET, " " + Totp.code(RFC_SECRET, now).substring(0, 3) + " " + Totp.code(RFC_SECRET, now).substring(3), now)).isEqualTo(now);
        assertThat(Totp.matchingStep(RFC_SECRET, "12345", now)).isEqualTo(-1);
        assertThat(Totp.matchingStep(RFC_SECRET, "abcdef", now)).isEqualTo(-1);
        assertThat(Totp.matchingStep(RFC_SECRET, null, now)).isEqualTo(-1);
    }

    @Test
    void otpauthLinkHasWhatAuthenticatorAppsExpect() {
        String uri = Totp.otpauthUri("Family Wealth", "asha@example.test", RFC_SECRET);
        assertThat(uri).startsWith("otpauth://totp/Family%20Wealth:asha%40example.test?secret=GEZDGNBVGY3TQOJQGEZDGNBVGY3TQOJQ")
                .contains("issuer=Family%20Wealth").contains("digits=6").contains("period=30");
    }
}
