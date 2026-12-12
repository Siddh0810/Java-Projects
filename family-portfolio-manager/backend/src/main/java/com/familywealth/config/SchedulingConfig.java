package com.familywealth.config;

import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;

/** Enables @Scheduled jobs; each job decides with its own property whether it runs in this instance. */
@Configuration
@EnableScheduling
public class SchedulingConfig {
}
