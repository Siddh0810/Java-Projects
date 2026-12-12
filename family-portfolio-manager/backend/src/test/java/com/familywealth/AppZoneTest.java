package com.familywealth;

import org.junit.jupiter.api.Test;

import java.time.DateTimeException;
import java.time.ZoneId;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class AppZoneTest {
    @Test
    void defaultsToIndiaAndRejectsUnknownZones() {
        assertThat(FamilyWealthApplication.appZone(null)).isEqualTo(ZoneId.of("Asia/Kolkata"));
        assertThat(FamilyWealthApplication.appZone(" ")).isEqualTo(ZoneId.of("Asia/Kolkata"));
        assertThat(FamilyWealthApplication.appZone("Europe/London")).isEqualTo(ZoneId.of("Europe/London"));
        assertThatThrownBy(() -> FamilyWealthApplication.appZone("Mars/Base")).isInstanceOf(DateTimeException.class);
    }
}
