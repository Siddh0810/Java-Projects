package com.familywealth.marketdata;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import java.time.LocalDate;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

public interface MarketPriceRepository extends JpaRepository<MarketPrice, Long> {

    /** Latest valid price per instrument (INVALID rows are never used for valuation). */
    @Query(value = """
            select distinct on (instrument_id) * from market_prices
            where instrument_id in (?1) and quality_status <> 'INVALID'
            order by instrument_id, price_date desc, fetched_at desc""", nativeQuery = true)
    List<MarketPrice> findLatest(Collection<Long> instrumentIds);

    List<MarketPrice> findTop400ByInstrumentIdOrderByPriceDateDesc(Long instrumentId);

    Optional<MarketPrice> findByInstrumentIdAndPriceDateAndProvider(Long instrumentId, LocalDate date, String provider);

    /** Every usable price on or before {@code upTo} for the instruments, oldest first (for as-of-date valuation). */
    @Query("select p from MarketPrice p where p.instrumentId in ?1 and p.priceDate <= ?2 and p.quality <> ?3 order by p.instrumentId, p.priceDate, p.fetchedAt")
    List<MarketPrice> findHistory(Collection<Long> instrumentIds, LocalDate upTo, DataQuality excluded);

    @Query("select min(p.priceDate) from MarketPrice p where p.instrumentId = ?1")
    LocalDate findFirstPriceDate(Long instrumentId);

    /** Usable prices since a date (invalid ones excluded), oldest first; several rows per day are possible (providers). */
    @Query("select p from MarketPrice p where p.instrumentId in ?1 and p.priceDate >= ?2 and p.quality <> com.familywealth.marketdata.DataQuality.INVALID order by p.instrumentId, p.priceDate, p.fetchedAt")
    List<MarketPrice> findSince(Collection<Long> instrumentIds, java.time.LocalDate since);
}
