package com.familywealth.marketdata.provider;

import com.familywealth.instrument.Instrument;
import com.familywealth.marketdata.DataQuality;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.*;

/**
 * Historical mutual fund NAVs per scheme from mfapi.in, a free public mirror of AMFI data
 * (no key). Used for back-filling; the latest NAV comes from AMFI directly. Needs an AMFI scheme code.
 */
public class MfApiProvider implements MarketDataProvider {
    public static final String CODE = "MFAPI";
    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("dd-MM-yyyy");
    private final boolean enabled;
    private final String baseUrl;
    private final HttpFetcher http;
    private final ObjectMapper json = new ObjectMapper();

    public MfApiProvider(boolean enabled, String baseUrl, HttpFetcher http) {
        this.enabled = enabled;
        this.baseUrl = baseUrl == null ? "https://api.mfapi.in/mf" : baseUrl;
        this.http = http;
    }

    @Override public String code() { return CODE; }

    @Override
    public ProviderStatus status() {
        return new ProviderStatus(CODE, "mfapi.in NAV history", "Indian mutual fund NAV history", enabled, true, List.of(),
                enabled ? "Public mirror of AMFI NAVs, no key needed. Used only for history back-fill." : "Disabled together with AMFI");
    }

    @Override
    public boolean supports(Instrument i) {
        return i.getAssetType().isMutualFund() && i.getSchemeCode() != null;
    }

    @Override public boolean servesLatest() { return false; }

    @Override
    public List<ProviderPrice> latest(Collection<Instrument> instruments) {
        throw new ProviderException("NOT_SUPPORTED", "mfapi.in is used for history only");
    }

    @Override
    public List<ProviderPrice> history(Instrument instrument, LocalDate from, LocalDate to) {
        JsonNode root;
        try {
            root = json.readTree(http.get(baseUrl + "/" + instrument.getSchemeCode()));
        } catch (ProviderException e) {
            throw e;
        } catch (Exception e) {
            throw new ProviderException("UNEXPECTED_FORMAT", "mfapi.in returned something that is not JSON");
        }
        JsonNode data = root.path("data");
        if (!data.isArray() || data.isEmpty()) throw new ProviderException("NOT_FOUND", "No NAV history for scheme " + instrument.getSchemeCode());
        List<ProviderPrice> out = new ArrayList<>();
        for (JsonNode n : data) {
            LocalDate d;
            try {
                d = LocalDate.parse(n.path("date").asText(), DATE);
            } catch (DateTimeParseException e) {
                continue;
            }
            if (d.isBefore(from) || d.isAfter(to)) continue;
            BigDecimal nav = PriceSanity.parse(n.path("nav").asText(null));
            if (nav == null || nav.signum() <= 0) continue;
            out.add(new ProviderPrice(instrument.getId(), d, nav, "INR", "NAV", DataQuality.END_OF_DAY, null));
        }
        out.sort(Comparator.comparing(ProviderPrice::priceDate));
        return out;
    }
}
