package com.familywealth.watchlist;

import com.familywealth.marketdata.MarketPrice;
import com.familywealth.marketdata.MarketPriceRepository;
import com.familywealth.watchlist.WatchlistMath.PricePoint;
import org.springframework.stereotype.Component;

import java.time.LocalDate;
import java.util.*;

/** One price per instrument per day (the latest fetched, when several providers supplied one), oldest first. */
@Component
public class PriceHistory {
    private final MarketPriceRepository prices;

    public PriceHistory(MarketPriceRepository prices) {
        this.prices = prices;
    }

    public Map<Long, List<PricePoint>> since(Collection<Long> instrumentIds, LocalDate since) {
        if (instrumentIds.isEmpty()) return Map.of();
        Map<Long, TreeMap<LocalDate, PricePoint>> by = new HashMap<>();
        for (MarketPrice p : prices.findSince(instrumentIds, since)) {   // ordered by fetch time within a day: last one wins
            by.computeIfAbsent(p.getInstrumentId(), k -> new TreeMap<>()).put(p.getPriceDate(), new PricePoint(p.getPriceDate(), p.getPrice()));
        }
        Map<Long, List<PricePoint>> out = new HashMap<>();
        by.forEach((id, m) -> out.put(id, List.copyOf(m.values())));
        return out;
    }
}
