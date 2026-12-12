package com.familywealth.marketdata.provider;

import com.familywealth.config.AppProperties;
import com.familywealth.instrument.Instrument;
import com.familywealth.marketdata.DataQuality;

import java.time.LocalDate;
import java.util.*;

/**
 * Latest mutual fund NAVs from AMFI's public daily file (all schemes in one download, no key).
 * Schemes are matched by AMFI scheme code, then by ISIN.
 */
public class AmfiNavProvider implements MarketDataProvider {
    public static final String CODE = "AMFI";
    private final AppProperties.Amfi config;
    private final HttpFetcher http;

    public AmfiNavProvider(AppProperties.Amfi config, HttpFetcher http) {
        this.config = config;
        this.http = http;
    }

    @Override public String code() { return CODE; }

    @Override
    public ProviderStatus status() {
        return new ProviderStatus(CODE, "AMFI daily NAV", "Indian mutual fund NAVs (latest)", config.enabled(), true, List.of(),
                config.enabled() ? "Public data, no key needed. Published after market hours on business days." : "Disabled by AMFI_ENABLED=false");
    }

    @Override
    public boolean supports(Instrument i) {
        return i.getAssetType().isMutualFund() && (i.getSchemeCode() != null || i.getIsin() != null);
    }

    @Override public boolean servesHistory() { return false; }

    @Override
    public List<ProviderPrice> latest(Collection<Instrument> instruments) {
        if (instruments.isEmpty()) return List.of();
        AmfiNavParser.Result parsed = AmfiNavParser.parse(http.get(config.latestUrl()));
        Map<String, AmfiNavParser.Nav> byCode = new HashMap<>();
        Map<String, AmfiNavParser.Nav> byIsin = new HashMap<>();
        for (AmfiNavParser.Nav n : parsed.navs()) {
            byCode.put(n.schemeCode(), n);
            n.isins().forEach(isin -> byIsin.put(isin, n));
        }
        List<ProviderPrice> out = new ArrayList<>();
        for (Instrument i : instruments) {
            AmfiNavParser.Nav n = i.getSchemeCode() != null ? byCode.get(i.getSchemeCode()) : null;
            if (n == null && i.getIsin() != null) n = byIsin.get(i.getIsin().toUpperCase(Locale.ROOT));
            if (n == null) continue;
            out.add(new ProviderPrice(i.getId(), n.date(), n.nav(), "INR", "NAV", DataQuality.END_OF_DAY, null));
        }
        return out;
    }

    @Override
    public List<ProviderPrice> history(Instrument instrument, LocalDate from, LocalDate to) {
        throw new ProviderException("NOT_SUPPORTED", "AMFI daily file has latest NAVs only");
    }
}
