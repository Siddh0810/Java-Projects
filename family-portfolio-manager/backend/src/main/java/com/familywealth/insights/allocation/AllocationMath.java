package com.familywealth.insights.allocation;

import com.familywealth.networth.NetWorthItem;
import com.familywealth.transaction.domain.AssetType;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.*;

/** Asset classes, the current mix against the family's target, and how to get back to it. */
public final class AllocationMath {
    private AllocationMath() {}

    public enum AssetClass { EQUITY, DEBT, HYBRID, GOLD, REAL_ESTATE, CASH, OTHER }

    private static final BigDecimal HUNDRED = BigDecimal.valueOf(100);
    private static final Set<String> EQUITY_FUNDS = Set.of("LARGE_CAP", "MID_CAP", "SMALL_CAP", "FLEXI_CAP", "MULTI_CAP", "LARGE_AND_MID_CAP",
            "ELSS", "INDEX", "SECTORAL", "INTERNATIONAL");

    /** Where an investment belongs. Funds by their category; ETFs by category or, failing that, their name (gold, liquid). */
    public static AssetClass of(AssetType type, String fundCategory, String name) {
        String n = name == null ? "" : name.toUpperCase(Locale.ROOT);
        return switch (type) {
            case STOCK -> AssetClass.EQUITY;
            case MUTUAL_FUND, ETF -> {
                if (fundCategory != null) {
                    if (EQUITY_FUNDS.contains(fundCategory)) yield AssetClass.EQUITY;
                    if (fundCategory.equals("DEBT")) yield AssetClass.DEBT;
                    if (fundCategory.equals("LIQUID")) yield AssetClass.CASH;
                    if (fundCategory.equals("HYBRID")) yield AssetClass.HYBRID;
                }
                if (n.contains("GOLD")) yield AssetClass.GOLD;
                if (n.contains("LIQUID") || n.contains("OVERNIGHT") || n.contains("MONEY MARKET")) yield AssetClass.CASH;
                if (n.contains("GILT") || n.contains("BOND") || n.contains("DEBT") || n.contains("CORPORATE")) yield AssetClass.DEBT;
                if (n.contains("HYBRID") || n.contains("BALANCED")) yield AssetClass.HYBRID;
                yield type == AssetType.ETF ? AssetClass.EQUITY : AssetClass.OTHER;
            }
            case BOND, FIXED_DEPOSIT, RECURRING_DEPOSIT, PPF, EPF -> AssetClass.DEBT;
            case GOLD, SOVEREIGN_GOLD_BOND -> AssetClass.GOLD;
            case REAL_ESTATE -> AssetClass.REAL_ESTATE;
            case CASH -> AssetClass.CASH;
            default -> AssetClass.OTHER;
        };
    }

    public static AssetClass of(NetWorthItem.Category c) {
        return switch (c) {
            case FIXED_DEPOSIT, RECURRING_DEPOSIT, PPF, EPF, BOND -> AssetClass.DEBT;
            case BANK_BALANCE, CASH -> AssetClass.CASH;
            case PHYSICAL_GOLD, SOVEREIGN_GOLD_BOND -> AssetClass.GOLD;
            case REAL_ESTATE -> AssetClass.REAL_ESTATE;
            default -> AssetClass.OTHER;
        };
    }

    public record Target(AssetClass assetClass, BigDecimal targetPct, BigDecimal bandPct) {}

    public enum Status { IN_BAND, OVER, UNDER, NO_TARGET }

    public record Row(AssetClass assetClass, BigDecimal value, BigDecimal pct, BigDecimal targetPct, BigDecimal bandPct, BigDecimal driftPct,
                      Status status, BigDecimal toTarget, BigDecimal fromNewMoney) {}

    public record Plan(BigDecimal total, BigDecimal newMoney, List<Row> rows, boolean rebalanceNeeded) {}

    /**
     * toTarget: buy (+) or sell (−) to be exactly on target now. fromNewMoney: how to split fresh money so the mix moves
     * towards the target without selling (underweight classes first, then by target).
     */
    public static Plan plan(Map<AssetClass, BigDecimal> values, List<Target> targets, BigDecimal newMoney) {
        BigDecimal total = values.values().stream().reduce(BigDecimal.ZERO, BigDecimal::add);
        BigDecimal money = newMoney == null ? BigDecimal.ZERO : newMoney.max(BigDecimal.ZERO);
        Map<AssetClass, Target> byClass = new EnumMap<>(AssetClass.class);
        targets.forEach(t -> byClass.put(t.assetClass(), t));
        BigDecimal after = total.add(money);

        Map<AssetClass, BigDecimal> need = new EnumMap<>(AssetClass.class);
        BigDecimal needSum = BigDecimal.ZERO;
        for (Target t : targets) {
            BigDecimal want = after.multiply(t.targetPct()).divide(HUNDRED, 2, RoundingMode.HALF_EVEN);
            BigDecimal gap = want.subtract(values.getOrDefault(t.assetClass(), BigDecimal.ZERO)).max(BigDecimal.ZERO);
            need.put(t.assetClass(), gap);
            needSum = needSum.add(gap);
        }
        Map<AssetClass, BigDecimal> fresh = new EnumMap<>(AssetClass.class);
        if (money.signum() > 0 && !targets.isEmpty()) {
            if (needSum.compareTo(money) >= 0 && needSum.signum() > 0) {
                for (var e : need.entrySet()) fresh.put(e.getKey(), money.multiply(e.getValue()).divide(needSum, 2, RoundingMode.HALF_EVEN));
            } else {
                BigDecimal left = money.subtract(needSum);
                BigDecimal targetSum = targets.stream().map(Target::targetPct).reduce(BigDecimal.ZERO, BigDecimal::add);
                for (Target t : targets) {
                    BigDecimal extra = targetSum.signum() == 0 ? BigDecimal.ZERO : left.multiply(t.targetPct()).divide(targetSum, 2, RoundingMode.HALF_EVEN);
                    fresh.put(t.assetClass(), need.get(t.assetClass()).add(extra));
                }
            }
        }

        Set<AssetClass> shown = new TreeSet<>(values.keySet());
        shown.addAll(byClass.keySet());
        List<Row> rows = new ArrayList<>();
        boolean rebalance = false;
        for (AssetClass c : shown) {
            BigDecimal v = values.getOrDefault(c, BigDecimal.ZERO);
            BigDecimal pct = total.signum() == 0 ? BigDecimal.ZERO : v.multiply(HUNDRED).divide(total, 2, RoundingMode.HALF_EVEN);
            Target t = byClass.get(c);
            if (t == null) {
                rows.add(new Row(c, v.setScale(2, RoundingMode.HALF_EVEN), pct, null, null, null, Status.NO_TARGET, null, fresh.get(c)));
                continue;
            }
            BigDecimal drift = pct.subtract(t.targetPct());
            Status s = drift.abs().compareTo(t.bandPct()) <= 0 ? Status.IN_BAND : drift.signum() > 0 ? Status.OVER : Status.UNDER;
            if (s != Status.IN_BAND) rebalance = true;
            BigDecimal toTarget = total.multiply(t.targetPct()).divide(HUNDRED, 2, RoundingMode.HALF_EVEN).subtract(v).setScale(2, RoundingMode.HALF_EVEN);
            rows.add(new Row(c, v.setScale(2, RoundingMode.HALF_EVEN), pct, t.targetPct(), t.bandPct(), drift, s, toTarget,
                    fresh.getOrDefault(c, money.signum() > 0 ? BigDecimal.ZERO.setScale(2) : null)));
        }
        return new Plan(total.setScale(2, RoundingMode.HALF_EVEN), money.setScale(2, RoundingMode.HALF_EVEN), rows, rebalance);
    }
}
