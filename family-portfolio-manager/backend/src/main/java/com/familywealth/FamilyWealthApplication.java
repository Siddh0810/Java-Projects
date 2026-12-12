package com.familywealth;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;

import java.time.ZoneId;
import java.util.TimeZone;

// No default in-memory user (Boot would otherwise create one and log its generated password); sign-in is JWT only.
@SpringBootApplication(exclude = org.springframework.boot.autoconfigure.security.servlet.UserDetailsServiceAutoConfiguration.class)
@ConfigurationPropertiesScan
public class FamilyWealthApplication {
    /** The family's calendar. "Today" (trade-date checks, due dates, valuation dates) follows this zone, not the server's. */
    static final String DEFAULT_ZONE = "Asia/Kolkata";

    public static void main(String[] args) {
        TimeZone.setDefault(TimeZone.getTimeZone(appZone(System.getenv("APP_TIME_ZONE"))));
        SpringApplication.run(FamilyWealthApplication.class, args);
    }

    static ZoneId appZone(String configured) {
        return ZoneId.of(configured == null || configured.isBlank() ? DEFAULT_ZONE : configured.strip());   // invalid zone fails startup loudly
    }
}
