package com.familywealth.instrument;

import com.familywealth.audit.AuditService;
import com.familywealth.common.exception.BusinessRuleException;
import com.familywealth.common.exception.ConflictException;
import com.familywealth.common.exception.NotFoundException;
import com.familywealth.common.response.PageResponse;
import com.familywealth.instrument.InstrumentDtos.*;
import com.familywealth.transaction.domain.AssetType;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class InstrumentService {
    private final InstrumentRepository repo;
    private final AuditService audit;

    public InstrumentService(InstrumentRepository repo, AuditService audit) {
        this.repo = repo;
        this.audit = audit;
    }

    @Transactional(readOnly = true)
    public PageResponse<InstrumentView> search(String q, AssetType type, int page, int size) {
        String query = q == null || q.isBlank() ? null : q.trim();
        return PageResponse.of(repo.search(query, type, com.familywealth.auth.security.CurrentUser.get().householdId(), com.familywealth.common.response.Paging.of(page, size, 100)), InstrumentView::of);
    }

    @Transactional(readOnly = true)
    public InstrumentView get(Long id) { return InstrumentView.of(load(id)); }

    @Transactional
    public InstrumentView create(InstrumentRequest req) {
        Instrument i = new Instrument();
        apply(i, req);
        assertUnique(i, null);
        // Without a market identifier the instrument describes something only this family owns: keep it private.
        if (!i.hasMarketIdentifier()) com.familywealth.auth.security.CurrentUser.find().ifPresent(p -> i.setHouseholdId(p.householdId()));
        repo.save(i);
        audit.record("INSTRUMENT", i.getId(), "CREATE", null, req, null);
        return InstrumentView.of(i);
    }

    @Transactional
    public InstrumentView update(Long id, InstrumentRequest req) {
        Instrument i = load(id);
        var me = com.familywealth.auth.security.CurrentUser.get();
        // Shared instruments are the platform administrator's; a family administrator may edit their own private ones.
        if (!me.isPlatformAdmin() && !(me.isAdmin() && me.householdId().equals(i.getHouseholdId()))) {
            throw new com.familywealth.common.exception.ForbiddenException("Only the person who runs the app can change shared instruments");
        }
        if (i.getAssetType() != req.assetType()) {
            throw new BusinessRuleException("ASSET_TYPE_IMMUTABLE", "Asset type cannot be changed once an instrument exists");
        }
        var before = InstrumentView.of(i);
        apply(i, req);
        assertUnique(i, id);
        audit.record("INSTRUMENT", id, "UPDATE", before, req, null);
        return InstrumentView.of(i);
    }

    /** Another family's private instrument is "not found". System code (no signed-in user) sees everything. */
    public Instrument load(Long id) {
        var me = com.familywealth.auth.security.CurrentUser.find();
        return (me.isPresent() ? repo.findVisible(id, me.get().householdId()) : repo.findById(id))
                .orElseThrow(() -> new NotFoundException("Instrument", id));
    }

    private void assertUnique(Instrument i, Long selfId) {
        if (i.getSymbol() != null && i.getExchange() != null) {
            repo.findBySymbolAndExchange(i.getSymbol(), i.getExchange()).filter(o -> !o.getId().equals(selfId)).ifPresent(o -> {
                throw new ConflictException("DUPLICATE_INSTRUMENT", i.getSymbol() + " on " + i.getExchange() + " already exists (id " + o.getId() + ")");
            });
        }
        if (i.getSchemeCode() != null) {
            repo.findBySchemeCode(i.getSchemeCode()).filter(o -> !o.getId().equals(selfId)).ifPresent(o -> {
                throw new ConflictException("DUPLICATE_INSTRUMENT", "Scheme code " + i.getSchemeCode() + " already exists (id " + o.getId() + ")");
            });
        }
    }

    private static void apply(Instrument i, InstrumentRequest r) {
        if (r.assetType() == AssetType.MUTUAL_FUND && blank(r.schemeCode()) && blank(r.isin())) {
            throw new BusinessRuleException("SCHEME_CODE_REQUIRED", "Mutual funds need an AMFI scheme code or ISIN for NAV matching");
        }
        if ((r.assetType() == AssetType.STOCK || r.assetType() == AssetType.ETF) && (blank(r.symbol()) || blank(r.exchange()))) {
            throw new BusinessRuleException("SYMBOL_REQUIRED", "Stocks and ETFs need a symbol and exchange");
        }
        i.setAssetType(r.assetType());
        i.setName(r.name().trim());
        i.setSymbol(blank(r.symbol()) ? null : r.symbol().trim().toUpperCase());
        i.setExchange(blank(r.exchange()) ? null : r.exchange());
        i.setIsin(blank(r.isin()) ? null : r.isin());
        i.setSchemeCode(blank(r.schemeCode()) ? null : r.schemeCode());
        i.setAmc(r.amc());
        i.setFundCategory(r.fundCategory() == null ? null : r.fundCategory().name());
        i.setPlanType(blank(r.planType()) ? null : r.planType());
        i.setOptionType(blank(r.optionType()) ? null : r.optionType());
        i.setSector(r.sector());
        i.setMarketCapBucket(blank(r.marketCapBucket()) ? null : r.marketCapBucket());
        i.setCurrency(blank(r.currency()) ? defaultCurrency(r.exchange()) : r.currency());
        i.setProviderSymbol(blank(r.providerSymbol()) ? null : r.providerSymbol().strip());
    }

    private static String defaultCurrency(String exchange) {
        return "NASDAQ".equals(exchange) || "NYSE".equals(exchange) ? "USD" : "LSE".equals(exchange) ? "GBP" : "INR";
    }

    private static boolean blank(String s) { return s == null || s.isBlank(); }
}
