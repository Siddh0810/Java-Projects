package com.familywealth.security;

import com.familywealth.common.response.ApiError;
import com.familywealth.common.exception.ApiException;
import com.familywealth.common.exception.GlobalExceptionHandler;
import com.familywealth.config.AppProperties;
import com.familywealth.storage.FileStorage;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.mock.web.MockHttpServletRequest;

import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.SQLException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Regression tests for the chaos experiments (December 2026): failures are answered clearly, never as a bare 500. */
class ResilienceTest {

    @Test
    void aLostDatabaseConnectionIsReportedAsTemporarilyUnavailable() {
        var handler = new GlobalExceptionHandler();
        var req = new MockHttpServletRequest("GET", "/api/v1/family-members");
        var res = handler.handleDatabaseDown(new org.hibernate.exception.JDBCConnectionException("down", new SQLException("refused")), req);
        assertThat(res.getStatusCode().value()).isEqualTo(503);
        ApiError body = res.getBody();
        assertThat(body.code()).isEqualTo("DATABASE_UNAVAILABLE");
        assertThat(body.message()).contains("Nothing was saved");
    }

    @Test
    void unwritableStorageAndMissingFilesGiveClearMessages(@TempDir Path dir) throws Exception {
        Path blocked = dir.resolve("blocked");
        Files.writeString(blocked, "a file where the storage folder should be");
        FileStorage broken = new FileStorage(props(blocked.resolve("files").toString()));
        assertThatThrownBy(() -> broken.store("documents", new byte[]{1, 2, 3}))
                .isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.getCode()).isEqualTo("STORAGE_UNAVAILABLE"));

        FileStorage ok = new FileStorage(props(dir.resolve("ok").toString()));
        String key = ok.reserve("documents");
        assertThatThrownBy(() -> ok.read(key))
                .isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.getCode()).isEqualTo("FILE_MISSING"));
    }

    private static AppProperties props(String root) {
        return new AppProperties(null, null, null, null, null, null, new AppProperties.Storage(root), null, null);
    }
}
