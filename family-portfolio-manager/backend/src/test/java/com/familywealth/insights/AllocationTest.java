package com.familywealth.insights;

import com.familywealth.insights.allocation.AllocationMath;
import com.familywealth.insights.allocation.AllocationMath.AssetClass;
import com.familywealth.insights.allocation.AllocationMath.Target;
import com.familywealth.networth.NetWorthItem;
import com.familywealth.transaction.domain.AssetType;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.*;

import static org.assertj.core.api.Assertions.assertThat;

class AllocationTest {

    static Map<AssetClass, BigDecimal> values(Object... kv) {
        Map<AssetClass, BigDecimal> m = new EnumMap<>(AssetClass.class);
        for (int i = 0; i < kv.length; i += 2) m.put((AssetClass) kv[i], new BigDecimal((String) kv[i + 1]));
        return m;
    }

    static final List<Target> SEVENTY_TWENTY_TEN = List.of(new Target(AssetClass.EQUITY, new BigDecimal("70"), new BigDecimal("5")),
            new Target(AssetClass.DEBT, new BigDecimal("20"), new BigDecimal("5")), new Target(AssetClass.GOLD, new BigDecimal("10"), new BigDecimal("5")));

    @Test
    void showsDriftAndWhatToBuyOrSellToBeOnTarget() {
        var p = AllocationMath.plan(values(AssetClass.EQUITY, "800000", AssetClass.DEBT, "150000", AssetClass.GOLD, "50000"), SEVENTY_TWENTY_TEN, null);
        var eq = p.rows().stream().filter(r -> r.assetClass() == AssetClass.EQUITY).findFirst().orElseThrow();
        assertThat(eq.pct()).isEqualByComparingTo("80");
        assertThat(eq.driftPct()).isEqualByComparingTo("10");
        assertThat(eq.status()).isEqualTo(AllocationMath.Status.OVER);
        assertThat(eq.toTarget()).isEqualByComparingTo("-100000");        // sell 1 lakh to reach 70%
        var gold = p.rows().stream().filter(r -> r.assetClass() == AssetClass.GOLD).findFirst().orElseThrow();
        assertThat(gold.status()).isEqualTo(AllocationMath.Status.IN_BAND);  // 5% vs 10% target, band 5
        assertThat(gold.toTarget()).isEqualByComparingTo("50000");
        assertThat(p.rebalanceNeeded()).isTrue();
    }

    @Test
    void newMoneyGoesToUnderweightClassesFirstWithoutSelling() {
        var v = values(AssetClass.EQUITY, "800000", AssetClass.DEBT, "150000", AssetClass.GOLD, "50000");
        var p = AllocationMath.plan(v, SEVENTY_TWENTY_TEN, new BigDecimal("100000"));
        // after 1.1 lakh total: debt needs 220000-150000=70000, gold 110000-50000=60000 → 130000 > 100000, split 70:60
        var debt = p.rows().stream().filter(r -> r.assetClass() == AssetClass.DEBT).findFirst().orElseThrow();
        var gold = p.rows().stream().filter(r -> r.assetClass() == AssetClass.GOLD).findFirst().orElseThrow();
        var eq = p.rows().stream().filter(r -> r.assetClass() == AssetClass.EQUITY).findFirst().orElseThrow();
        assertThat(debt.fromNewMoney()).isEqualByComparingTo("53846.15");
        assertThat(gold.fromNewMoney()).isEqualByComparingTo("46153.85");
        assertThat(eq.fromNewMoney()).isEqualByComparingTo("0");
        assertThat(debt.fromNewMoney().add(gold.fromNewMoney()).add(eq.fromNewMoney())).isEqualByComparingTo("100000");
    }

    @Test
    void moneyBeyondTheGapsIsSplitByTarget() {
        var p = AllocationMath.plan(values(AssetClass.EQUITY, "70", AssetClass.DEBT, "20", AssetClass.GOLD, "10"), SEVENTY_TWENTY_TEN, new BigDecimal("1000"));
        var eq = p.rows().stream().filter(r -> r.assetClass() == AssetClass.EQUITY).findFirst().orElseThrow();
        assertThat(eq.fromNewMoney()).isEqualByComparingTo("700");
        assertThat(p.rebalanceNeeded()).isFalse();
    }

    @Test
    void classesWithoutATargetAreShownButNotJudged() {
        var p = AllocationMath.plan(values(AssetClass.EQUITY, "100", AssetClass.REAL_ESTATE, "900"), List.of(), null);
        assertThat(p.rows()).allMatch(r -> r.status() == AllocationMath.Status.NO_TARGET);
        assertThat(p.rebalanceNeeded()).isFalse();
    }

    @Test
    void investmentsAreClassifiedSensibly() {
        assertThat(AllocationMath.of(AssetType.STOCK, null, "Infosys")).isEqualTo(AssetClass.EQUITY);
        assertThat(AllocationMath.of(AssetType.MUTUAL_FUND, "LIQUID", "X")).isEqualTo(AssetClass.CASH);
        assertThat(AllocationMath.of(AssetType.MUTUAL_FUND, "HYBRID", "X")).isEqualTo(AssetClass.HYBRID);
        assertThat(AllocationMath.of(AssetType.ETF, null, "Nippon India ETF Gold BeES")).isEqualTo(AssetClass.GOLD);
        assertThat(AllocationMath.of(AssetType.ETF, null, "Nifty 50 ETF")).isEqualTo(AssetClass.EQUITY);
        assertThat(AllocationMath.of(AssetType.MUTUAL_FUND, null, "Some Gilt Fund")).isEqualTo(AssetClass.DEBT);
        assertThat(AllocationMath.of(AssetType.MUTUAL_FUND, null, "Mystery Fund")).isEqualTo(AssetClass.OTHER);
        assertThat(AllocationMath.of(NetWorthItem.Category.PPF)).isEqualTo(AssetClass.DEBT);
        assertThat(AllocationMath.of(NetWorthItem.Category.PHYSICAL_GOLD)).isEqualTo(AssetClass.GOLD);
        assertThat(AllocationMath.of(NetWorthItem.Category.BANK_BALANCE)).isEqualTo(AssetClass.CASH);
    }
}
