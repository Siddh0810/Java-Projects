package com.familywealth.household;

import com.familywealth.config.AppProperties;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * Settings the platform administrator changes in the app. The sign-up mode defaults to REGISTRATION_MODE from the
 * environment until it is set here.
 */
@Component
public class PlatformSettings {
    static final String SIGNUP_MODE = "signup_mode";
    private final JdbcTemplate jdbc;
    private final AppProperties props;

    public PlatformSettings(JdbcTemplate jdbc, AppProperties props) {
        this.jdbc = jdbc;
        this.props = props;
    }

    public AppProperties.RegistrationMode signupMode() {
        var v = jdbc.query("select value from platform_settings where key = ?", (rs, i) -> rs.getString(1), SIGNUP_MODE);
        if (!v.isEmpty()) {
            try {
                return AppProperties.RegistrationMode.valueOf(v.getFirst());
            } catch (IllegalArgumentException ignored) { /* fall back to the environment */ }
        }
        return props.security().registrationMode();
    }

    /** True once the platform administrator has chosen a mode in the app. */
    public boolean isSet() {
        Integer n = jdbc.queryForObject("select count(*) from platform_settings where key = ?", Integer.class, SIGNUP_MODE);
        return n != null && n > 0;
    }

    public void setSignupMode(AppProperties.RegistrationMode mode, Long userId) {
        jdbc.update("""
                insert into platform_settings (key, value, updated_by, updated_at) values (?, ?, ?, now())
                on conflict (key) do update set value = excluded.value, updated_by = excluded.updated_by, updated_at = now()""",
                SIGNUP_MODE, mode.name(), userId);
    }
}
