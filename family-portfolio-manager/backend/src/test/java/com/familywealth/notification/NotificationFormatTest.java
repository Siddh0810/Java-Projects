package com.familywealth.notification;

import org.junit.jupiter.api.Test;

import java.math.BigDecimal;

import static org.assertj.core.api.Assertions.assertThat;

class NotificationFormatTest {
    @Test
    void rupeesUseIndianGrouping() {
        assertThat(NotificationChecks.money(new BigDecimal("1234567.5"), 0)).isEqualTo("₹12,34,568");
        assertThat(NotificationChecks.money(new BigDecimal("985.5"), 4)).isEqualTo("₹985.50");
        assertThat(NotificationChecks.money(new BigDecimal("90.4410"), 4)).isEqualTo("₹90.441");
        assertThat(NotificationChecks.money(new BigDecimal("5000"), 0)).isEqualTo("₹5,000");
        assertThat(NotificationChecks.money(new BigDecimal("999"), 0)).isEqualTo("₹999");
        assertThat(NotificationChecks.money(new BigDecimal("123456789.126"), 2)).isEqualTo("₹12,34,56,789.13");
        assertThat(NotificationChecks.money(new BigDecimal("-24.5"), 2)).isEqualTo("−₹24.50");
    }

    @Test
    void everyTypeHasSaneDefaults() {
        for (NotificationType t : NotificationType.values()) {
            assertThat(t.label).isNotBlank();
            assertThat(t.thresholdUnit == null).isEqualTo(t.defaultThreshold == null);
        }
        assertThat(NotificationType.PROVIDER_FAILURE.adminOnly).isTrue();
    }
}
