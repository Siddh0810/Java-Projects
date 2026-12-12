package com.familywealth.marketdata.provider;

import java.math.BigDecimal;
import java.time.LocalDate;

/** 1 {@code from} = {@code rate} {@code to}, as of {@code date}. */
public record ProviderFxRate(String from, String to, LocalDate date, BigDecimal rate) {}
