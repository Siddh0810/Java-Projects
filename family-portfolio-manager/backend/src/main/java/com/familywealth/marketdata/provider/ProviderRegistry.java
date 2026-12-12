package com.familywealth.marketdata.provider;

import com.familywealth.config.AppProperties;
import com.familywealth.instrument.Instrument;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.ZoneId;
import java.util.List;
import java.util.Optional;

/**
 * The configured providers in priority order. Selection is by capability (does it support this
 * instrument, is it enabled and configured), so adding a provider means adding it here and
 * nothing else changes.
 */
@Component
public class ProviderRegistry {
    private final List<MarketDataProvider> providers;

    @org.springframework.beans.factory.annotation.Autowired
    public ProviderRegistry(AppProperties props) {
        AppProperties.MarketData md = props.marketData();
        this.providers = List.of(
                new AmfiNavProvider(md.amfi(), new JdkHttpFetcher("AMFI", md.httpTimeout())),
                new MfApiProvider(md.amfi().enabled(), null, new JdkHttpFetcher("mfapi.in", md.httpTimeout())),
                new EodhdProvider(md.eodhd(), new JdkHttpFetcher("EODHD", md.httpTimeout()), Clock.system(ZoneId.of(md.zone()))),
                // keyless fallback for NSE-listed securities; EODHD (when configured) comes first for intraday quotes
                new NseBhavcopyProvider(md.nseBhavcopyEnabled(), new JdkHttpFetcher("NSE", md.httpTimeout()), Clock.system(ZoneId.of(md.zone())), 150));
    }

    /** For tests. */
    public ProviderRegistry(List<MarketDataProvider> providers) {
        this.providers = List.copyOf(providers);
    }

    public List<MarketDataProvider> all() { return providers; }

    public List<ProviderStatus> statuses() { return providers.stream().map(MarketDataProvider::status).toList(); }

    /** First usable provider for the latest price of this instrument. */
    public Optional<MarketDataProvider> forLatest(Instrument i) {
        return providers.stream().filter(p -> p.servesLatest() && p.status().usable() && p.supports(i)).findFirst();
    }

    public Optional<MarketDataProvider> forHistory(Instrument i) {
        return providers.stream().filter(p -> p.servesHistory() && p.status().usable() && p.supports(i)).findFirst();
    }

    public Optional<MarketDataProvider> forFx() {
        return providers.stream().filter(p -> p.supportsFx() && p.status().usable()).findFirst();
    }

    /**
     * Why an instrument cannot be priced automatically: either a provider exists but lacks settings
     * (named), or no provider covers it at all.
     */
    public String unavailableReason(Instrument i, boolean history) {
        for (MarketDataProvider p : providers) {
            if (!p.supports(i) || (history ? !p.servesHistory() : !p.servesLatest())) continue;
            ProviderStatus s = p.status();
            if (!s.enabled()) return s.name() + " is disabled";
            if (!s.configured()) return s.name() + " is not configured: set " + String.join(", ", s.missingSettings());
        }
        if (i.getAssetType().isMutualFund()) return "Add the AMFI scheme code" + (history ? "" : " or ISIN") + " to this scheme so it can be matched";
        return "No market data provider covers " + i.getAssetType() + (i.getExchange() == null ? "" : " on " + i.getExchange())
                + ". Enter prices manually, or set a provider symbol on the instrument.";
    }
}
