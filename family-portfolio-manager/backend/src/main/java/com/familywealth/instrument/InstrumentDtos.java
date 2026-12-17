package com.familywealth.instrument;

import com.familywealth.transaction.domain.AssetType;
import jakarta.validation.constraints.*;

public final class InstrumentDtos {
    private InstrumentDtos() {}

    public enum MutualFundCategory { LARGE_CAP, MID_CAP, SMALL_CAP, FLEXI_CAP, MULTI_CAP, LARGE_AND_MID_CAP, ELSS, INDEX,
        DEBT, LIQUID, HYBRID, INTERNATIONAL, SECTORAL, OTHER }

    public static final String[] SUPPORTED_EXCHANGES = {"NSE", "BSE", "NASDAQ", "NYSE", "LSE", "OTHER"};

    public record InstrumentRequest(
            @NotNull AssetType assetType,
            @NotBlank @Size(max = 250) String name,
            @Size(max = 40) String symbol,
            @Pattern(regexp = "^(NSE|BSE|NASDAQ|NYSE|LSE|OTHER)?$", message = "Supported exchanges: NSE, BSE, NASDAQ, NYSE, LSE, OTHER") String exchange,
            @Pattern(regexp = "^([A-Z]{2}[A-Z0-9]{9}[0-9])?$", message = "Invalid ISIN") String isin,
            @Pattern(regexp = "^[0-9]{0,10}$", message = "AMFI scheme code must be numeric") String schemeCode,
            @Size(max = 150) String amc,
            MutualFundCategory fundCategory,
            @Pattern(regexp = "^(DIRECT|REGULAR)?$") String planType,
            @Pattern(regexp = "^(GROWTH|IDCW_PAYOUT|IDCW_REINVEST)?$") String optionType,
            @Size(max = 100) String sector,
            @Pattern(regexp = "^(LARGE|MID|SMALL|MICRO)?$") String marketCapBucket,
            @Pattern(regexp = "^[A-Z]{3}$") String currency,
            /** Ticker used by the market data provider when it differs from symbol/exchange, e.g. "500325.BSE". */
            @Size(max = 60) @Pattern(regexp = "^[A-Za-z0-9.&_^-]*$", message = "Letters, digits and . & _ ^ - only") String providerSymbol) {}

    public record InstrumentView(Long id, AssetType assetType, String name, String symbol, String exchange, String isin,
                                 String schemeCode, String amc, String fundCategory, String planType, String optionType,
                                 String sector, String marketCapBucket, String currency, boolean active, String providerSymbol,
                                 /** Only this family sees it (added without a market identifier). */ boolean privateToFamily) {
        public static InstrumentView of(Instrument i) {
            return new InstrumentView(i.getId(), i.getAssetType(), i.getName(), i.getSymbol(), i.getExchange(), i.getIsin(),
                    i.getSchemeCode(), i.getAmc(), i.getFundCategory(), i.getPlanType(), i.getOptionType(), i.getSector(),
                    i.getMarketCapBucket(), i.getCurrency(), i.isActive(), i.getProviderSymbol(), i.getHouseholdId() != null);
        }
    }
}
