package com.familywealth.security;

import com.familywealth.auth.service.JwtService;
import com.familywealth.config.AppProperties;
import com.familywealth.importer.parse.ExcelGridReader;
import com.familywealth.importer.parse.ImportParseException;
import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;

import java.io.ByteArrayOutputStream;
import java.time.Duration;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Regression tests for the security review (December 2026). */
class SecurityHardeningTest {

    private static AppProperties props(String secret) {
        return new AppProperties(null, null, null, new AppProperties.Security(secret, Duration.ofMinutes(15), Duration.ofDays(14), Duration.ofMinutes(30),
                true, 5, Duration.ofMinutes(15), AppProperties.RegistrationMode.INVITE_ONLY, 20, 600, null, null), null, null, null, null, null);
    }

    @Test
    void theSecretOncePublishedInTheSourceIsRefused() {
        MockEnvironment env = new MockEnvironment();
        env.setActiveProfiles("dev");
        assertThatThrownBy(() -> new JwtService(props("ZGV2LW9ubHktc2VjcmV0LWNoYW5nZS1tZS1mYW1pbHktd2VhbHRoLW1hbmFnZXItMjU2Yml0cw=="), env))
                .hasMessageContaining("published");
    }

    @Test
    void withoutASecretOnlyDevelopmentStartsAndThenWithARandomKey() throws Exception {
        MockEnvironment dev = new MockEnvironment();
        dev.setActiveProfiles("dev");
        JwtService a = new JwtService(props(""), dev), b = new JwtService(props(""), dev);
        // Two runs never share a key: a token from one is rejected by the other.
        var user = new com.familywealth.auth.entity.User();
        user.setEmail("x@example.test");
        String token = a.issueAccessToken(withId(user));
        assertThat(a.parse(token)).isPresent();
        assertThat(b.parse(token)).isEmpty();

        MockEnvironment prod = new MockEnvironment();
        prod.setActiveProfiles("prod");
        assertThatThrownBy(() -> new JwtService(props(""), prod)).hasMessageContaining("JWT_SECRET is not configured");
    }

    @Test
    void anExcelFileThatUnpacksToHugeSizeIsRefusedInsteadOfFillingMemory() throws Exception {
        // A tiny .xlsx-shaped zip whose sheet unpacks to 80 MB of zeros (a "zip bomb").
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (ZipOutputStream z = new ZipOutputStream(out)) {
            z.putNextEntry(new ZipEntry("[Content_Types].xml"));
            z.write("<?xml version=\"1.0\"?><Types xmlns=\"http://schemas.openxmlformats.org/package/2006/content-types\"/>".getBytes());
            z.closeEntry();
            z.putNextEntry(new ZipEntry("xl/worksheets/sheet1.xml"));
            byte[] zeros = new byte[1024 * 1024];
            for (int i = 0; i < 80; i++) z.write(zeros);
            z.closeEntry();
        }
        assertThat(out.size()).isLessThan(1024 * 1024);
        assertThatThrownBy(() -> ExcelGridReader.read(out.toByteArray(), null, 100)).isInstanceOf(ImportParseException.class);
        // ... and the cause is the size limit, which is in force once the reader is loaded.
        assertThat(org.apache.poi.openxml4j.util.ZipSecureFile.getMaxEntrySize()).isEqualTo(50L * 1024 * 1024);
    }

    private static com.familywealth.auth.entity.User withId(com.familywealth.auth.entity.User u) throws Exception {
        var f = com.familywealth.auth.entity.User.class.getDeclaredField("id");
        f.setAccessible(true);
        f.set(u, 42L);
        return u;
    }
}
