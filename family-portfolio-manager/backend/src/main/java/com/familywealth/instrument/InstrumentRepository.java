package com.familywealth.instrument;

import com.familywealth.transaction.domain.AssetType;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import java.util.Optional;

public interface InstrumentRepository extends JpaRepository<Instrument, Long> {
    @Query("""
            select i from Instrument i
            where (i.householdId is null or i.householdId = :householdId)
              and (:assetType is null or i.assetType = :assetType)
              and (:q is null or lower(i.name) like lower(concat('%', :q, '%'))
                   or lower(i.symbol) like lower(concat('%', :q, '%'))
                   or i.schemeCode = :q or upper(i.isin) = upper(:q))
            order by i.name""")
    Page<Instrument> search(String q, AssetType assetType, Long householdId, Pageable pageable);

    /** An instrument the household may use: shared, or private to that household. */
    @Query("select i from Instrument i where i.id = ?1 and (i.householdId is null or i.householdId = ?2)")
    Optional<Instrument> findVisible(Long id, Long householdId);

    @Query("select i from Instrument i where upper(i.symbol) = upper(?1) and upper(i.exchange) = upper(?2)")
    Optional<Instrument> findBySymbolAndExchange(String symbol, String exchange);

    Optional<Instrument> findBySchemeCode(String schemeCode);

    @Query("select i from Instrument i where upper(i.isin) = upper(?1) and i.active = true")
    java.util.List<Instrument> findByIsin(String isin);

    @Query("select i from Instrument i where upper(i.symbol) = upper(?1) and i.active = true")
    java.util.List<Instrument> findBySymbol(String symbol);

    @Query("select i from Instrument i where lower(i.name) = lower(?1) and i.active = true")
    java.util.List<Instrument> findByNameIgnoreCase(String name);
}
