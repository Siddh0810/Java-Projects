package com.familywealth.marketdata;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import java.time.LocalDate;
import java.util.Optional;

public interface FxRateRepository extends JpaRepository<FxRate, Long> {
    @Query(value = """
            select * from fx_rates where from_currency = ?1 and to_currency = ?2
            order by rate_date desc, fetched_at desc limit 1""", nativeQuery = true)
    Optional<FxRate> findLatest(String from, String to);

    Optional<FxRate> findByFromCurrencyAndToCurrencyAndRateDateAndProvider(String from, String to, LocalDate date, String provider);

    @Query("select r from FxRate r where r.toCurrency = ?1 and r.fromCurrency in ?2 and r.rateDate <= ?3 order by r.fromCurrency, r.rateDate, r.fetchedAt")
    java.util.List<FxRate> findHistory(String to, java.util.Collection<String> from, LocalDate upTo);
}
