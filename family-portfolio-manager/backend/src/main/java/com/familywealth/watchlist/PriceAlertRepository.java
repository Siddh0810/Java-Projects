package com.familywealth.watchlist;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import java.util.Collection;
import java.util.List;

public interface PriceAlertRepository extends JpaRepository<PriceAlert, Long> {
    List<PriceAlert> findByItemIdInOrderByIdAsc(Collection<Long> itemIds);

    /** Active alerts on live watchlists, with the owning user and instrument: [alert, userId, instrumentId, watchlistId]. */
    @Query("""
            select a, w.userId, i.instrumentId, w.id from PriceAlert a, WatchlistItem i, Watchlist w
            where a.itemId = i.id and i.watchlistId = w.id and w.deletedAt is null and a.active = true""")
    List<Object[]> findActiveWithOwner();
}
