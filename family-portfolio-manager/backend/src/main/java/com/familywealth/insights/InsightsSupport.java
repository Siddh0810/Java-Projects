package com.familywealth.insights;

import com.familywealth.auth.security.CurrentUser;
import com.familywealth.common.exception.ForbiddenException;
import com.familywealth.family.service.AccessControlService;
import com.familywealth.family.service.FamilyMemberService;
import com.familywealth.holdings.dto.PortfolioDtos.HoldingView;
import com.familywealth.holdings.service.PortfolioValuationService;
import com.familywealth.instrument.Instrument;
import com.familywealth.instrument.InstrumentRepository;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.util.*;
import java.util.function.Function;
import java.util.stream.Collectors;

/** What every Insights feature needs: the member scope, write permission, and today's priced holdings. */
@Component
public class InsightsSupport {
    private final AccessControlService access;
    private final FamilyMemberService members;
    private final PortfolioValuationService valuation;
    private final InstrumentRepository instruments;

    public InsightsSupport(AccessControlService access, FamilyMemberService members, PortfolioValuationService valuation,
                           InstrumentRepository instruments) {
        this.access = access;
        this.members = members;
        this.valuation = valuation;
        this.instruments = instruments;
    }

    /** Members in view: a saved group, chosen members, or everyone the caller can see. Refuses members outside that. */
    public Set<Long> scope(List<Long> memberIds, Long groupId) {
        return access.resolveScope(groupId != null ? members.groupMemberIds(groupId) : memberIds);
    }

    public Long household() { return access.householdId(); }

    /** Read-only users can look but not change the family's insight settings. */
    public void assertCanWrite() {
        if (CurrentUser.get().isReadOnly()) throw new ForbiddenException("Read-only users cannot change this");
    }

    /** A holding with its instrument, priced or not. */
    public record Position(HoldingView holding, Instrument instrument) {
        public boolean priced() { return holding.marketValueBase() != null; }
        public BigDecimal value() { return holding.marketValueBase(); }
    }

    public record Positions(List<Position> priced, List<Position> unpriced) {
        public BigDecimal total() { return priced.stream().map(Position::value).reduce(BigDecimal.ZERO, BigDecimal::add); }
    }

    /** Open holdings of the scope, split into priced ones and ones without a usable price (never counted as zero). */
    public Positions positions(Set<Long> scope) {
        List<HoldingView> hs = valuation.holdings(new PortfolioValuationService.Scope(scope, null, null, false));
        Map<Long, Instrument> ins = instruments.findAllById(hs.stream().map(HoldingView::instrumentId).collect(Collectors.toSet())).stream()
                .collect(Collectors.toMap(Instrument::getId, Function.identity()));
        List<Position> priced = new ArrayList<>(), unpriced = new ArrayList<>();
        for (HoldingView h : hs) {
            if (h.quantity() == null || h.quantity().signum() == 0) continue;
            Position p = new Position(h, ins.get(h.instrumentId()));
            (p.priced() ? priced : unpriced).add(p);
        }
        return new Positions(priced, unpriced);
    }

    public static String unpricedNote(Positions p) {
        return p.unpriced().isEmpty() ? null
                : p.unpriced().size() + " holding(s) have no current price and are left out (never counted as zero): "
                + p.unpriced().stream().map(x -> x.holding().instrumentName()).distinct().limit(5).collect(Collectors.joining(", "))
                + (p.unpriced().size() > 5 ? ", …" : "") + ".";
    }
}
