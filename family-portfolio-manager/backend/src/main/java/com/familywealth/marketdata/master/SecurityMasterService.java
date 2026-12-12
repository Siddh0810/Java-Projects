package com.familywealth.marketdata.master;

import com.familywealth.config.AppProperties;
import com.familywealth.marketdata.provider.HttpFetcher;
import com.familywealth.marketdata.provider.JdkHttpFetcher;
import com.familywealth.marketdata.provider.ProviderException;
import com.familywealth.transaction.domain.AssetType;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.time.Instant;
import java.util.*;

/**
 * ISIN → NSE symbol lookup from NSE's public listing files (main board, SME, ETFs), downloaded on
 * demand and cached for 12 hours. Used to create instruments for broker reports that identify shares
 * by ISIN and name only. Securities listed only on BSE are not in these files; the user supplies their
 * symbol.
 */
@Service
public class SecurityMasterService {
    static final String BASE = "https://nsearchives.nseindia.com";
    private static final Map<String, AssetType> FILES = new LinkedHashMap<>();
    static {
        FILES.put(BASE + "/content/equities/EQUITY_L.csv", AssetType.STOCK);
        FILES.put(BASE + "/emerge/corporates/content/SME_EQUITY_L.csv", AssetType.STOCK);
        FILES.put(BASE + "/content/equities/eq_etfseclist.csv", AssetType.ETF);
    }

    private final HttpFetcher http;
    private volatile Map<String, NseListParser.Listing> cache;
    private volatile Instant loadedAt;

    @Autowired
    public SecurityMasterService(AppProperties props) {
        this(new JdkHttpFetcher("NSE", props.marketData().httpTimeout()));
    }

    public SecurityMasterService(HttpFetcher http) {
        this.http = http;
    }

    /** Listings by ISIN. Throws {@link ProviderException} (with a readable reason) if NSE cannot be reached. */
    public Map<String, NseListParser.Listing> byIsin() {
        Map<String, NseListParser.Listing> c = cache;
        if (c != null && loadedAt.isAfter(Instant.now().minus(Duration.ofHours(12)))) return c;
        synchronized (this) {
            if (cache != null && loadedAt.isAfter(Instant.now().minus(Duration.ofHours(12)))) return cache;
            Map<String, NseListParser.Listing> m = new HashMap<>();
            for (var f : FILES.entrySet()) {
                try {
                    for (NseListParser.Listing l : NseListParser.parse(http.get(f.getKey()), f.getValue())) m.putIfAbsent(l.isin(), l);
                } catch (IllegalArgumentException e) {
                    throw new ProviderException("UNEXPECTED_FORMAT", "NSE listing file changed format: " + f.getKey().substring(BASE.length()));
                }
            }
            cache = Map.copyOf(m);
            loadedAt = Instant.now();
            return cache;
        }
    }
}
