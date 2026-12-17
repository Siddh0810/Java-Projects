package com.familywealth.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.time.Duration;
import java.util.List;

@ConfigurationProperties(prefix = "app")
public record AppProperties(
        String baseCurrency,
        String frontendUrl,
        Cors cors,
        Security security,
        Mail mail,
        MarketData marketData,
        Storage storage,
        Imports imports,
        Analytics analytics) {

    /** Benchmarks are NSE-listed index ETFs, priced from NSE's daily closing prices like any holding. */
    public record Analytics(List<Benchmark> benchmarks) {
        public Analytics {
            if (benchmarks == null || benchmarks.isEmpty()) {
                benchmarks = List.of(new Benchmark("NIFTYBEES", "Nifty 50"), new Benchmark("JUNIORBEES", "Nifty Next 50"),
                        new Benchmark("MID150BEES", "Nifty Midcap 150"), new Benchmark("GOLDBEES", "Gold"));
            }
        }
    }

    public record Benchmark(String symbol, String name) {}

    public record Cors(List<String> allowedOrigins) {}

    public record Security(
            String jwtSecret,
            Duration accessTokenTtl,
            Duration refreshTokenTtl,
            Duration passwordResetTtl,
            boolean refreshCookieSecure,
            int maxFailedLogins,
            Duration lockoutDuration,
            RegistrationMode registrationMode,
            int authRateLimitPerMinute,
            /** Requests per minute per client to the whole API (default 600). */
            Integer apiRateLimitPerMinute,
            /** Signed out after this long without activity (default 30 minutes). */
            Duration sessionIdleTimeout,
            /** Password needed again after this long, however active (default 7 days). */
            Duration sessionMaxAge) {
        public Duration idleTimeout() { return sessionIdleTimeout == null ? Duration.ofMinutes(30) : sessionIdleTimeout; }
        public Duration maxAge() { return sessionMaxAge == null ? Duration.ofDays(7) : sessionMaxAge; }
    }

    /** INVITE_ONLY: new families join with an invite link. OPEN: anyone can create a family space. FIRST_USER_ONLY is the old name of INVITE_ONLY. */
    public enum RegistrationMode { OPEN, INVITE_ONLY, FIRST_USER_ONLY }

    public record Mail(String from) {}

    /**
     * @param schedulerEnabled run the scheduled refresh jobs in this instance
     * @param zone             time zone for schedules and "today" (exchange calendar), e.g. Asia/Kolkata
     */
    public record MarketData(int staleAfterDays, boolean schedulerEnabled, String zone, Duration httpTimeout,
                             Amfi amfi, Eodhd eodhd, Boolean nseBhavcopyEnabled) {
        public MarketData {
            if (zone == null || zone.isBlank()) zone = "Asia/Kolkata";
            if (httpTimeout == null) httpTimeout = Duration.ofSeconds(30);
            if (amfi == null) amfi = new Amfi(true, null, null);
            if (eodhd == null) eodhd = new Eodhd(null, null);
            if (nseBhavcopyEnabled == null) nseBhavcopyEnabled = true;
        }
    }

    /** AMFI publishes NAVs publicly; no credentials are needed. */
    public record Amfi(boolean enabled, String latestUrl, String historyUrl) {
        public Amfi {
            if (latestUrl == null || latestUrl.isBlank()) latestUrl = "https://www.amfiindia.com/spages/NAVAll.txt";
            if (historyUrl == null || historyUrl.isBlank()) historyUrl = "https://portal.amfiindia.com/DownloadNAVHistoryReport_Po.aspx";
        }
    }

    /** EOD Historical Data (eodhd.com): stocks/ETFs on NSE, BSE, US, LSE and FX. Needs an API key. */
    public record Eodhd(String apiKey, String baseUrl) {
        public Eodhd {
            if (baseUrl == null || baseUrl.isBlank()) baseUrl = "https://eodhd.com/api";
        }

        public boolean configured() { return apiKey != null && !apiKey.isBlank(); }
    }

    public record Storage(String root) {}

    public record Imports(long maxFileBytes, int maxRows) {}
}
