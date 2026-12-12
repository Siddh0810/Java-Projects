package com.familywealth.watchlist;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import java.util.List;

public interface WatchlistRepository extends JpaRepository<Watchlist, Long> {
    @Query("select w from Watchlist w where w.userId = ?1 and w.deletedAt is null order by w.createdAt, w.id")
    List<Watchlist> findForUser(Long userId);
}
