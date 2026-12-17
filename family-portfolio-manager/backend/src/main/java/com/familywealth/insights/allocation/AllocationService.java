package com.familywealth.insights.allocation;

import com.familywealth.audit.AuditService;
import com.familywealth.common.exception.BusinessRuleException;
import com.familywealth.insights.InsightsSupport;
import com.familywealth.insights.allocation.AllocationMath.AssetClass;
import com.familywealth.networth.NetWorthItem;
import com.familywealth.networth.NetWorthService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotNull;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.*;

/** The family's asset mix against its target. Targets are saved per family; values come from holdings and net worth. */
@Service
public class AllocationService {
    private final NamedParameterJdbcTemplate jdbc;
    private final InsightsSupport support;
    private final NetWorthService netWorth;
    private final AuditService audit;

    public AllocationService(NamedParameterJdbcTemplate jdbc, InsightsSupport support, NetWorthService netWorth, AuditService audit) {
        this.jdbc = jdbc;
        this.support = support;
        this.netWorth = netWorth;
        this.audit = audit;
    }

    public record TargetRequest(@NotNull AssetClass assetClass, @NotNull @DecimalMin("0") @DecimalMax("100") BigDecimal targetPct,
                                @DecimalMin("0") @DecimalMax("50") BigDecimal bandPct) {}

    public record TargetsRequest(@NotNull List<@Valid TargetRequest> targets) {}

    public record AllocationView(AllocationMath.Plan plan, List<AllocationMath.Target> targets, Map<AssetClass, List<String>> contents,
                                 List<String> notes) {}

    @Transactional(readOnly = true)
    public List<AllocationMath.Target> targets() {
        return jdbc.query("select asset_class, target_pct, band_pct from allocation_targets where household_id = :h order by asset_class",
                new MapSqlParameterSource("h", support.household()),
                (rs, n) -> new AllocationMath.Target(AssetClass.valueOf(rs.getString(1)), rs.getBigDecimal(2), rs.getBigDecimal(3)));
    }

    @Transactional
    public List<AllocationMath.Target> setTargets(TargetsRequest req) {
        support.assertCanWrite();
        Set<AssetClass> seen = EnumSet.noneOf(AssetClass.class);
        BigDecimal sum = BigDecimal.ZERO;
        for (TargetRequest t : req.targets()) {
            if (!seen.add(t.assetClass())) throw new BusinessRuleException("DUPLICATE_CLASS", t.assetClass() + " appears twice");
            sum = sum.add(t.targetPct());
        }
        if (!req.targets().isEmpty() && sum.subtract(BigDecimal.valueOf(100)).abs().compareTo(new BigDecimal("0.01")) > 0) {
            throw new BusinessRuleException("TARGETS_NOT_100", "The targets must add up to 100% (they add up to " + sum.stripTrailingZeros().toPlainString() + "%)");
        }
        var h = new MapSqlParameterSource("h", support.household());
        // Saves from two screens at once take turns (the family's row is the lock), so neither fails on a half-replaced set.
        jdbc.queryForObject("select id from households where id = :h for update", h, Long.class);
        jdbc.update("delete from allocation_targets where household_id = :h", h);
        for (TargetRequest t : req.targets()) {
            jdbc.update("insert into allocation_targets (household_id, asset_class, target_pct, band_pct) values (:h, :c, :t, :b)",
                    new MapSqlParameterSource("h", support.household()).addValue("c", t.assetClass().name()).addValue("t", t.targetPct())
                            .addValue("b", t.bandPct() == null ? new BigDecimal("5") : t.bandPct()));
        }
        audit.record("ALLOCATION_TARGETS", support.household(), "UPDATE", null, req.targets(), null);
        return targets();
    }

    @Transactional(readOnly = true)
    public AllocationView allocation(Set<Long> scope, BigDecimal newMoney) {
        InsightsSupport.Positions ps = support.positions(scope);
        Map<AssetClass, BigDecimal> values = new EnumMap<>(AssetClass.class);
        Map<AssetClass, List<String>> contents = new EnumMap<>(AssetClass.class);
        for (InsightsSupport.Position p : ps.priced()) {
            var i = p.instrument();
            AssetClass c = AllocationMath.of(i.getAssetType(), i.getFundCategory(), i.getName());
            values.merge(c, p.value(), BigDecimal::add);
            contents.computeIfAbsent(c, k -> new ArrayList<>()).add(i.getName());
        }
        int notValued = 0;
        for (var item : netWorth.overview(scope, LocalDate.now()).items()) {
            if (item.kind() != NetWorthItem.Kind.ASSET) continue;
            if (item.familyShare() == null) { notValued++; continue; }
            AssetClass c = AllocationMath.of(item.category());
            values.merge(c, item.familyShare(), BigDecimal::add);
            contents.computeIfAbsent(c, k -> new ArrayList<>()).add(item.name());
        }
        contents.replaceAll((k, v) -> v.stream().distinct().sorted().toList());
        List<String> notes = new ArrayList<>();
        String unpriced = InsightsSupport.unpricedNote(ps);
        if (unpriced != null) notes.add(unpriced);
        if (notValued > 0) notes.add(notValued + " net worth item(s) have no current value and are left out.");
        notes.add("Funds are placed by their category (set it under Instruments); hybrid funds are shown as their own class.");
        notes.add("Rebalancing by selling can create tax; directing new money to the underweight classes avoids that.");
        return new AllocationView(AllocationMath.plan(values, targets(), newMoney), targets(), contents, notes);
    }
}
