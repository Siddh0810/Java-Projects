package com.familywealth.holdings.dto;

import com.familywealth.marketdata.DataQuality;
import com.familywealth.transaction.domain.AssetType;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

public final class PortfolioDtos {
    private PortfolioDtos() {}

    /**
     * One position with its valuation. When no usable price exists, marketValueBase and
     * unrealizedPnlBase are null (never zero) and valuationStatus says why.
     */
    public record HoldingView(
            Long holdingId, Long familyMemberId, String memberName, Long accountId, String accountName,
            Long instrumentId, String instrumentName, String symbol, String exchange, String schemeCode, AssetType assetType,
            String category, String sector, String currency,
            BigDecimal quantity, BigDecimal averageCost, BigDecimal costBasis, BigDecimal costBasisBase,
            BigDecimal price, LocalDate priceDate, DataQuality priceQuality, String priceProvider, Instant priceFetchedAt,
            BigDecimal fxRate, BigDecimal marketValueBase, BigDecimal unrealizedPnlBase, BigDecimal unrealizedPnlPct,
            BigDecimal realizedPnlBase, BigDecimal incomeBase, BigDecimal expensedChargesBase, BigDecimal portfolioWeightPct,
            String valuationStatus, LocalDate firstAcquiredOn, LocalDate lastTransactionOn) {}

    public record Bucket(String key, String label, BigDecimal costBasisBase, BigDecimal marketValueBase,
                         BigDecimal unrealizedPnlBase, BigDecimal realizedPnlBase, BigDecimal incomeBase,
                         int holdings, int unpricedHoldings, BigDecimal allocationPct) {}

    public record PortfolioSummary(
            String baseCurrency, Instant calculatedAt, List<Long> memberIds,
            BigDecimal investedCostBase, BigDecimal marketValueBase, BigDecimal unrealizedPnlBase, BigDecimal unrealizedPnlPct,
            BigDecimal realizedPnlBase, BigDecimal incomeBase, BigDecimal taxesWithheldBase, BigDecimal expensedChargesBase,
            BigDecimal totalPnlBase, int openHoldings, int pricedHoldings, int unpricedHoldings, int staleHoldings,
            boolean valuationComplete, LocalDate oldestPriceDate,
            List<Bucket> byAssetType, List<Bucket> byMember, List<String> notes) {}

    public record LotView(Long id, Long sourceTransactionId, int sequence, LocalDate acquiredOn, String origin,
                          BigDecimal originalQuantity, BigDecimal remainingQuantity, BigDecimal originalCost,
                          BigDecimal remainingCost, BigDecimal remainingCostBase) {}

    public record DisposalView(Long id, Long holdingId, Long familyMemberId, Long instrumentId, String instrumentName,
                               AssetType assetType, Long disposalTransactionId, LocalDate acquiredOn, LocalDate disposedOn,
                               BigDecimal quantity, BigDecimal costBase, BigDecimal proceedsBase, BigDecimal realizedPnlBase,
                               int holdingPeriodDays) {}
}
