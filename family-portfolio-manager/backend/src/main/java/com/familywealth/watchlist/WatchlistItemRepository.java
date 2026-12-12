package com.familywealth.watchlist;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

public interface WatchlistItemRepository extends JpaRepository<WatchlistItem, Long> {
    List<WatchlistItem> findByWatchlistIdInOrderByIdAsc(Collection<Long> watchlistIds);
    Optional<WatchlistItem> findByWatchlistIdAndInstrumentId(Long watchlistId, Long instrumentId);

    /** Instruments on any live watchlist: kept in the scheduled price refresh. */
    @Query("select distinct i.instrumentId from WatchlistItem i, Watchlist w where w.id = i.watchlistId and w.deletedAt is null")
    List<Long> findWatchedInstrumentIds();

    @Query("select i from WatchlistItem i, Watchlist w where w.id = i.watchlistId and w.deletedAt is null and i.addedPrice is null")
    List<WatchlistItem> findWithoutReferencePrice();
}
