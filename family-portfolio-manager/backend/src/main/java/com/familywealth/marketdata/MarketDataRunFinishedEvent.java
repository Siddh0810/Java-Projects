package com.familywealth.marketdata;

/** Published when a market data run ends, whatever its outcome. {@code firstProblem} is the first warning or error message, if any. */
public record MarketDataRunFinishedEvent(Long runId, String type, String status, int requested, int failed, String firstProblem) {}
