import type { DayChange, FamilyMember, Holding, Page, PortfolioHistory, PortfolioSummary, Returns, Transaction, UserView } from '../api/types';

// Made-up data only.
export const ADMIN: UserView = { id: 1, email: 'admin@example.test', fullName: 'Admin', roles: ['ADMIN'], enabled: true };
export const MEMBER_USER: UserView = { id: 2, email: 'asha@example.test', fullName: 'Asha', roles: ['FAMILY_MEMBER'], linkedMemberId: 10, enabled: true };
export const READER: UserView = { id: 3, email: 'reader@example.test', fullName: 'Reader', roles: ['READ_ONLY'], enabled: true };

export const MEMBERS: FamilyMember[] = [
  { id: 10, fullName: 'Asha', relationship: 'SELF', canEdit: true },
  { id: 11, fullName: 'Ravi', relationship: 'SPOUSE', canEdit: true },
];

const bucket = (key: string, label: string, cost: number, mv: number, holdings: number, unpriced = 0) => ({
  key, label, costBasisBase: cost, marketValueBase: mv, unrealizedPnlBase: mv - cost, realizedPnlBase: 0, incomeBase: 0, holdings, unpricedHoldings: unpriced,
  allocationPct: undefined,
});

export function summary(over: Partial<PortfolioSummary> = {}): PortfolioSummary {
  return {
    baseCurrency: 'INR', calculatedAt: '2026-12-11T12:00:00Z', memberIds: [10, 11], investedCostBase: 200000, marketValueBase: 236500,
    unrealizedPnlBase: 36500, unrealizedPnlPct: 18.25, realizedPnlBase: 4200, incomeBase: 1300, taxesWithheldBase: 130, expensedChargesBase: 450,
    totalPnlBase: 41550, openHoldings: 3, pricedHoldings: 3, unpricedHoldings: 0, staleHoldings: 0, valuationComplete: true, oldestPriceDate: '2026-12-11',
    byAssetType: [bucket('STOCK', 'STOCK', 150000, 176500, 2), bucket('MUTUAL_FUND', 'MUTUAL_FUND', 50000, 60000, 1)],
    byMember: [bucket('10', 'Asha', 120000, 146500, 2), bucket('11', 'Ravi', 80000, 90000, 1)],
    notes: ['Realized P&L uses FIFO lot matching.'], ...over,
  };
}

export function holding(over: Partial<Holding> = {}): Holding {
  return {
    holdingId: 1, familyMemberId: 10, memberName: 'Asha', accountId: 100, accountName: 'Broker', instrumentId: 1000, instrumentName: 'Sample Industries',
    symbol: 'SAMPLEIND', exchange: 'NSE', assetType: 'STOCK', currency: 'INR', quantity: 100, averageCost: 1000, costBasis: 100000, costBasisBase: 100000,
    price: 1250, priceDate: '2026-12-11', priceQuality: 'END_OF_DAY', priceProvider: 'NSE_BHAVCOPY', marketValueBase: 125000, unrealizedPnlBase: 25000,
    unrealizedPnlPct: 25, realizedPnlBase: 0, incomeBase: 0, expensedChargesBase: 0, portfolioWeightPct: 52.85, valuationStatus: 'PRICED', ...over,
  };
}

export const DAY: DayChange = { date: '2026-12-11', previousDate: '2026-12-10', marketValueBase: 236500, previousMarketValueBase: 234000, changeBase: 2500,
  changePct: 1.07, complete: true, unpricedPositions: 0 };

export const RETURNS: Returns = { asOf: '2026-12-11', since: '2024-04-01', moneyIn: 200000, moneyOut: 0, currentValue: 236500, gain: 41550, xirr: 14.2,
  unpricedHoldings: 0, benchmarks: [], byMember: [], holdings: [], notes: [] } as unknown as Returns;

export const HISTORY: PortfolioHistory = {
  points: [
    { date: '2026-12-09', investedBase: 200000, marketValueBase: 230000, unrealizedPnlBase: 30000, totalPnlBase: 35000, openPositions: 3, unpricedPositions: 0, stalePositions: 0, complete: true },
    { date: '2026-12-10', investedBase: 200000, marketValueBase: 234000, unrealizedPnlBase: 34000, totalPnlBase: 39000, openPositions: 3, unpricedPositions: 0, stalePositions: 0, complete: true },
    { date: '2026-12-11', investedBase: 200000, marketValueBase: 236500, unrealizedPnlBase: 36500, totalPnlBase: 41550, openPositions: 3, unpricedPositions: 0, stalePositions: 0, complete: true },
  ], updating: false, firstDate: '2026-12-09',
};

export const page = <T,>(content: T[]): Page<T> => ({ content, page: 0, size: content.length || 20, totalElements: content.length, totalPages: 1 });

export const TXN: Transaction = {
  id: 501, familyMemberId: 10, accountId: 100, instrumentId: 1000, instrumentName: 'Sample Industries', instrumentSymbol: 'SAMPLEIND', assetType: 'STOCK',
  type: 'BUY', tradeDate: '2026-12-01', quantity: 100, price: 1000, grossAmount: 100000, charges: 0, taxes: 0, netAmount: 100000, currency: 'INR', fxRate: 1,
  source: 'MANUAL', status: 'ACTIVE', createdAt: '2026-12-01T10:00:00Z', updatedAt: '2026-12-01T10:00:00Z',
};
