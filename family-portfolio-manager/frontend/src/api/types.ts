// Mirrors backend DTOs. Money/quantities arrive as JSON numbers serialized from BigDecimal; they are
// only ever displayed here, never used for financial calculations (those happen on the server).
export type Role = 'ADMIN' | 'FAMILY_MEMBER' | 'READ_ONLY' | 'PLATFORM_ADMIN';

/** The signed-in user's family space. */
export interface Household { id: number; name: string; createdAt: string; members: number; users: number }
/** What the platform administrator sees about a family: names, sizes and dates only. */
export interface HouseholdSummary { id: number; name: string; createdAt: string; members: number; users: number; lastSignIn?: string }
export type InviteStatus = 'OPEN' | 'USED' | 'REVOKED' | 'EXPIRED';
export interface Invite { id: number; note?: string; createdAt: string; expiresAt: string; usedAt?: string; householdId?: number; revokedAt?: string; status: InviteStatus }
export interface CreatedInvite { invite: Invite; token: string; link: string }
export type SignupMode = 'OPEN' | 'INVITE_ONLY';
export interface SignupSetting { mode: SignupMode; fromEnvironment: boolean }
export interface RegistrationStatus { registrationOpen: boolean; bootstrapRequired: boolean; inviteRequired: boolean }
export interface UserView {
  id: number; email: string; fullName: string; roles: Role[]; linkedMemberId?: number; enabled: boolean;
  /** Signs in with an authenticator-app code as well as the password. */
  twoFactorEnabled?: boolean;
  /** The family requires two-step sign-in. */
  twoFactorRequired?: boolean;
  /** Finished or skipped the first-time tour (false: show it). */
  tourCompleted?: boolean;
}
/** Password was right; a code is needed (answer at /auth/login/verify). */
export interface TwoFactorChallenge { twoFactorRequired: true; challenge: string; expiresIn: number }
export interface TwoFactorStatus { enabled: boolean; enabledAt?: string; recoveryCodesLeft: number; requiredByFamily: boolean; available: boolean; problem?: string }
export interface TwoFactorSetup { secret: string; otpauthUri: string; account: string; issuer: string }
export interface TokenResponse {
  accessToken: string; tokenType: string; expiresIn: number; user: UserView;
  /** Seconds without activity before the app signs out. */
  sessionIdleSeconds?: number;
  /** When this sign-in ends however active the user is (ISO time). */
  sessionExpiresAt?: string;
}

export const RELATIONSHIPS = ['SELF', 'SPOUSE', 'FATHER', 'MOTHER', 'SON', 'DAUGHTER', 'BROTHER', 'SISTER', 'GRANDFATHER', 'GRANDMOTHER', 'HUF', 'OTHER'] as const;
export type Relationship = (typeof RELATIONSHIPS)[number];
export interface FamilyMember { id: number; fullName: string; relationship: Relationship; dateOfBirth?: string; email?: string; phone?: string; panLast4?: string; notes?: string; canEdit: boolean }
export interface FamilyGroup { id: number; name: string; description?: string; memberIds: number[] }

export const ACCOUNT_TYPES = ['DEMAT', 'BROKERAGE', 'MUTUAL_FUND_FOLIO', 'BANK', 'FIXED_DEPOSIT', 'PPF', 'EPF', 'NPS', 'INTERNATIONAL_BROKERAGE', 'CRYPTO_EXCHANGE', 'OTHER'] as const;
export type OwnershipRole = 'PRIMARY' | 'JOINT' | 'NOMINEE' | 'GUARDIAN';
export interface Account {
  id: number; name: string; accountType: (typeof ACCOUNT_TYPES)[number]; institution?: string; accountRefMasked?: string;
  folioNumber?: string; baseCurrency: string; holdingMode: string; costBasisMethod: string; openedOn?: string; closedOn?: string;
  notes?: string; owners: { familyMemberId: number; role: OwnershipRole }[];
}

export const ASSET_TYPES = ['STOCK', 'ETF', 'MUTUAL_FUND', 'BOND', 'GOLD', 'SOVEREIGN_GOLD_BOND', 'FIXED_DEPOSIT', 'RECURRING_DEPOSIT', 'PPF', 'EPF', 'NPS', 'REAL_ESTATE', 'CASH', 'INSURANCE', 'CRYPTO', 'OTHER'] as const;
export type AssetType = (typeof ASSET_TYPES)[number];
export const MF_CATEGORIES = ['LARGE_CAP', 'MID_CAP', 'SMALL_CAP', 'FLEXI_CAP', 'MULTI_CAP', 'LARGE_AND_MID_CAP', 'ELSS', 'INDEX', 'DEBT', 'LIQUID', 'HYBRID', 'INTERNATIONAL', 'SECTORAL', 'OTHER'] as const;
export interface Instrument {
  id: number; assetType: AssetType; name: string; symbol?: string; exchange?: string; isin?: string; schemeCode?: string; amc?: string;
  fundCategory?: string; planType?: string; optionType?: string; sector?: string; marketCapBucket?: string; currency: string; active: boolean; providerSymbol?: string;
  /** Only this family sees it: added without an exchange symbol, scheme code or ISIN. */
  privateToFamily?: boolean;
}

export const SECURITY_TXN_TYPES = ['BUY', 'SELL', 'DIVIDEND', 'STOCK_SPLIT', 'BONUS_SHARES', 'RIGHTS_ISSUE', 'TRANSFER_IN', 'TRANSFER_OUT', 'CHARGES', 'OTHER_ADJUSTMENT'] as const;
export const MF_TXN_TYPES = ['LUMP_SUM_PURCHASE', 'SIP_PURCHASE', 'ADDITIONAL_PURCHASE', 'PARTIAL_REDEMPTION', 'FULL_REDEMPTION', 'IDCW_PAYOUT', 'IDCW_REINVESTMENT', 'SWITCH_IN', 'SWITCH_OUT', 'STAMP_DUTY', 'TRANSFER_IN', 'TRANSFER_OUT', 'CHARGES', 'OTHER_ADJUSTMENT'] as const;
export const CASH_TXN_TYPES = ['DEPOSIT', 'WITHDRAWAL', 'FEES', 'TAX', 'DIVIDEND_RECEIPT', 'CASH_ADJUSTMENT'] as const;
export type TransactionType = (typeof SECURITY_TXN_TYPES)[number] | (typeof MF_TXN_TYPES)[number] | (typeof CASH_TXN_TYPES)[number] | 'MERGER' | 'DEMERGER';

export interface Transaction {
  id: number; familyMemberId: number; accountId: number; instrumentId?: number; instrumentName?: string; instrumentSymbol?: string;
  assetType?: AssetType; type: TransactionType; leg?: 'IN' | 'OUT'; tradeDate: string; settlementDate?: string; quantity?: number;
  price?: number; grossAmount: number; charges: number; taxes: number; netAmount: number; currency: string; fxRate: number;
  ratioFrom?: number; ratioTo?: number; costApportionPct?: number; linkedTransactionId?: number; source: string;
  externalReference?: string; notes?: string; status: 'ACTIVE' | 'SUPERSEDED' | 'REVERSED'; supersedesId?: number;
  statusReason?: string; createdAt: string; updatedAt: string;
}
export interface Page<T> { content: T[]; page: number; size: number; totalElements: number; totalPages: number }

export type DataQuality = 'LIVE' | 'DELAYED' | 'END_OF_DAY' | 'LAST_KNOWN' | 'STALE' | 'MISSING' | 'INVALID' | 'MANUAL';
export interface Holding {
  holdingId: number; familyMemberId: number; memberName: string; accountId: number; accountName: string; instrumentId: number;
  instrumentName: string; symbol?: string; exchange?: string; schemeCode?: string; assetType: AssetType; category?: string; sector?: string;
  currency: string; quantity: number; averageCost?: number; costBasis: number; costBasisBase: number; price?: number; priceDate?: string;
  priceQuality: DataQuality; priceProvider?: string; priceFetchedAt?: string; fxRate?: number; marketValueBase?: number;
  unrealizedPnlBase?: number; unrealizedPnlPct?: number; realizedPnlBase: number; incomeBase: number; expensedChargesBase: number;
  portfolioWeightPct?: number; valuationStatus: string; firstAcquiredOn?: string; lastTransactionOn?: string;
}
export interface Bucket { key: string; label: string; costBasisBase: number; marketValueBase: number; unrealizedPnlBase: number; realizedPnlBase: number; incomeBase: number; holdings: number; unpricedHoldings: number; allocationPct?: number }
export interface PortfolioSummary {
  baseCurrency: string; calculatedAt: string; memberIds: number[]; investedCostBase: number; marketValueBase: number;
  unrealizedPnlBase: number; unrealizedPnlPct?: number; realizedPnlBase: number; incomeBase: number; taxesWithheldBase: number;
  expensedChargesBase: number; totalPnlBase: number; openHoldings: number; pricedHoldings: number; unpricedHoldings: number;
  staleHoldings: number; valuationComplete: boolean; oldestPriceDate?: string; byAssetType: Bucket[]; byMember: Bucket[]; notes: string[];
}
export interface Lot { id: number; sourceTransactionId: number; sequence: number; acquiredOn: string; origin: string; originalQuantity: number; remainingQuantity: number; originalCost: number; remainingCost: number; remainingCostBase: number }
export interface Disposal { id: number; holdingId: number; familyMemberId: number; instrumentId: number; instrumentName: string; assetType: AssetType; disposalTransactionId: number; acquiredOn: string; disposedOn: string; quantity: number; costBase: number; proceedsBase: number; realizedPnlBase: number; holdingPeriodDays: number }
export interface Mismatch { key: { memberId: number; accountId: number; instrumentId: number }; field: string; stored?: number; recalculated?: number; detail?: string }
export interface MemberPermission { familyMemberId: number; canView: boolean; canEdit: boolean }
export interface ApiError { status: number; code: string; message: string; fieldErrors?: { field: string; message: string }[] }

// ---- Imports (Phase 3) ----
export type ImportPreset = 'TEMPLATE' | 'ZERODHA_TRADEBOOK' | 'NUVAMA_PNL' | 'GROWW_PNL' | 'CAS_PDF' | 'CUSTOM' | 'HOLDINGS_STATEMENT';
export type ImportJobStatus = 'NEEDS_MAPPING' | 'READY' | 'COMPLETED' | 'COMPLETED_WITH_ERRORS' | 'RECONCILED' | 'CANCELLED' | 'FAILED' | 'REVERSED';
export type ImportRecordStatus = 'VALID' | 'WARNING' | 'INVALID' | 'DUPLICATE' | 'POSSIBLE_DUPLICATE' | 'SKIPPED' | 'IMPORTED' | 'REVERSED' | 'STATEMENT_ROW';
export type ImportField = 'MEMBER' | 'ACCOUNT' | 'TYPE' | 'TRADE_DATE' | 'SETTLEMENT_DATE' | 'SYMBOL' | 'EXCHANGE' | 'ISIN' | 'SCHEME_CODE'
  | 'INSTRUMENT_NAME' | 'QUANTITY' | 'PRICE' | 'GROSS_AMOUNT' | 'CHARGES' | 'TAXES' | 'CURRENCY' | 'FX_RATE' | 'RATIO_FROM' | 'RATIO_TO'
  | 'EXTERNAL_REFERENCE' | 'NOTES' | 'SEGMENT' | 'AVERAGE_COST' | 'MARKET_VALUE';
export interface ImportFieldInfo { field: ImportField; templateHeader: string; required: boolean }
export interface ImportJob {
  id: number; sourceCode: string; kind: 'TRANSACTIONS' | 'HOLDINGS'; preset: ImportPreset; fileFormat?: 'CSV' | 'XLSX' | 'XLS' | 'PDF';
  status: ImportJobStatus; fileName?: string; fileSize?: number; defaultMemberId?: number; defaultAccountId?: number;
  totalRecords: number; validRecords: number; importedRecords: number; duplicateRecords: number; failedRecords: number; warningCount: number;
  statusCounts: Partial<Record<ImportRecordStatus, number>>; pendingDecisions: number; errorSummary?: string; notices: string[];
  headers: string[]; columnMapping?: Partial<Record<ImportField, string>>; fields: ImportFieldInfo[];
  dateFormat?: string; defaultExchange?: string; sheetName?: string; sheetNames: string[]; statementDate?: string;
  createdBy?: number; createdAt: string; confirmedAt?: string; completedAt?: string; canCommit: boolean; canReverse: boolean;
}
export interface ImportIssue { field?: string; code: string; message: string }
export interface NormalizedImportRow {
  familyMemberId?: number; accountId?: number; instrumentId?: number; assetType?: AssetType; type?: TransactionType;
  tradeDate?: string; settlementDate?: string; quantity?: number; price?: number; grossAmount?: number; charges?: number; taxes?: number;
  currency?: string; externalReference?: string; notes?: string; averageCost?: number; marketValue?: number;
  memberLabel?: string; accountLabel?: string; instrumentLabel?: string; instrumentMappingKey?: string;
}
export interface ImportDuplicate {
  ledgerTransactionId: number; matchType: 'EXTERNAL_REF' | 'SAME_FILE' | 'SIMILAR'; score: number; tradeDate?: string; type?: TransactionType;
  quantity?: number; grossAmount?: number; externalReference?: string; source?: string;
}
export interface ImportRecordView {
  id: number; rowNumber: number; status: ImportRecordStatus; decision?: 'IMPORT' | 'SKIP'; raw: Record<string, string>;
  normalized?: NormalizedImportRow; errors: ImportIssue[]; warnings: ImportIssue[]; duplicates: ImportDuplicate[]; ledgerTransactionId?: number;
}
export type ReconciliationStatus = 'MATCHED' | 'QUANTITY_MISMATCH' | 'MISSING_IN_LEDGER' | 'MISSING_IN_STATEMENT' | 'UNRESOLVED';
export interface ReconciliationRow {
  id: number; familyMemberId?: number; memberName?: string; accountId?: number; accountName?: string; instrumentId?: number;
  instrumentLabel?: string; rowNumber?: number; statementQuantity?: number; ledgerQuantity?: number; difference?: number;
  statementAvgCost?: number; ledgerAvgCost?: number; statementValue?: number; status: ReconciliationStatus; resolutionNote?: string; acknowledgedAt?: string;
}
export type ImportMappingType = 'INSTRUMENT' | 'MEMBER' | 'ACCOUNT' | 'TRANSACTION_TYPE';
export interface ValueMapping { id: number; sourceCode: string; type: ImportMappingType; sourceValue: string; targetId?: number; targetValue?: string; targetLabel?: string; createdAt: string }

// ---- Market data (Phase 4) ----
export interface ProviderStatus { code: string; name: string; coverage: string; enabled: boolean; configured: boolean; missingSettings: string[]; note?: string }
export type RunStatus = 'RUNNING' | 'SUCCEEDED' | 'PARTIAL' | 'FAILED' | 'ABANDONED';
export interface MarketDataRun {
  id: number; type: 'PRICES' | 'FX' | 'BACKFILL'; trigger: 'SCHEDULED' | 'MANUAL'; status: RunStatus; startedAt: string; finishedAt?: string;
  requested: number; updated: number; unchanged: number; failed: number; unsupported: number;
  messages: { level: 'INFO' | 'WARN' | 'ERROR'; instrumentId?: number; text: string }[];
}
export interface CoverageRow {
  instrumentId: number; symbol?: string; name: string; assetType: string; exchange?: string; provider?: string; unavailableReason?: string;
  priceDate?: string; price?: number; currency: string; quality: DataQuality; priceSource?: string;
}

export interface MissingInstrument {
  isin: string; nameInFile?: string; symbolInFile?: string; rows: number; proposedSymbol?: string; proposedExchange?: 'NSE' | 'BSE';
  proposedName?: string; proposedType: AssetType; listedOnNse: boolean;
}
export interface MissingInstrumentsView { instruments: MissingInstrument[]; lookupProblem?: string }

// ---- Portfolio history (Phase 5) ----
export interface HistoryPoint {
  date: string; investedBase: number; marketValueBase: number; unrealizedPnlBase: number; totalPnlBase: number;
  openPositions: number; unpricedPositions: number; stalePositions: number; complete: boolean;
}
export interface PortfolioHistory { points: HistoryPoint[]; updating: boolean; firstDate?: string }
export interface DayChange {
  date: string; previousDate: string; marketValueBase: number; previousMarketValueBase: number; changeBase: number; changePct?: number;
  complete: boolean; unpricedPositions: number; note?: string;
}

// ---- Demerger review ----
export interface DemergerChild { instrumentId: number; label: string; quantity: number; cost: number; purchaseDates: string[]; firstPriceDate?: string }
export interface DemergerCandidate {
  familyMemberId: number; memberName: string; accountId: number; accountName: string; suggestedParentId?: number;
  parentOptions: { instrumentId: number; label: string }[]; children: DemergerChild[];
}
export interface DemergerResult {
  preview: boolean; parentLabel: string; parentPurchasesCorrected: number; costAddedToParent: number; parentCostOnDemergerDateBefore: number;
  parentCostAfter: number; notes: string[];
  children: { instrumentId: number; label: string; quantity: number; placeholderCost: number; costAfter: number; costApportionPct: number; placeholdersReversed: number }[];
}

// ---- Analytics (Phase 6) ----
export interface BenchmarkReturn { symbol: string; name: string; valueToday?: number; xirr?: number; reason?: string }
export interface MemberReturn { memberId: number; name: string; moneyIn: number; moneyOut: number; currentValue?: number; gain?: number; xirr?: number; reason?: string }
export interface HoldingReturn {
  holdingId: number; memberId: number; memberName: string; accountName: string; instrumentId: number; instrumentName: string; symbol?: string;
  assetType: string; open: boolean; since: string; days: number; moneyIn: number; moneyOut: number; currentValue?: number; gain?: number;
  absoluteReturnPct?: number; xirr?: number; reason?: string;
}
export interface Returns {
  asOf: string; since?: string; moneyIn: number; moneyOut: number; currentValue?: number; gain?: number; xirr?: number; reason?: string;
  unpricedHoldings: number; benchmarks: BenchmarkReturn[]; byMember: MemberReturn[]; holdings: HoldingReturn[]; notes: string[];
}

// ---- Reports (Phase 7) ----
export type GainTerm = 'SHORT_TERM' | 'LONG_TERM' | 'INTRADAY' | 'UNCLASSIFIED';
export interface GainRow {
  disposalId: number; memberId: number; memberName: string; instrumentId: number; instrumentName: string; assetType: string; category: string;
  acquiredOn: string; soldOn: string; holdingDays: number; quantity: number; cost: number; proceeds: number; gain: number; term: GainTerm;
  rule: string; flag?: string; financialYear: string;
}
export interface GainTotal { term: GainTerm; category: string; sales: number; cost: number; proceeds: number; gain: number; gains: number; losses: number }
export interface CapitalGains { financialYear: string; availableYears: string[]; totals: GainTotal[]; rows: GainRow[]; notes: string[] }
export interface IncomeRow {
  transactionId: number; date: string; financialYear: string; memberId: number; memberName: string; accountName: string; instrumentId?: number;
  instrumentName: string; type: string; gross: number; tds: number; net: number; reinvested: boolean;
}
export interface IncomeGroup { key: string; label: string; payments: number; gross: number; tds: number; net: number }
export interface YieldRow { instrumentId: number; instrumentName: string; memberName: string; incomeLast12Months: number; costBasis: number; yieldOnCostPct?: number; marketValue?: number; currentYieldPct?: number }
export interface Dividends {
  financialYear: string; availableYears: string[]; gross: number; tds: number; net: number; byMonth: IncomeGroup[]; byInstrument: IncomeGroup[];
  byMember: IncomeGroup[]; rows: IncomeRow[]; yields: YieldRow[]; notes: string[];
}

// ---- SIP manager (Phase 7) ----
export type SipFrequency = 'MONTHLY' | 'QUARTERLY' | 'WEEKLY';
export type SipStatus = 'ACTIVE' | 'PAUSED' | 'STOPPED';
export type InstalmentStatus = 'PAID' | 'DUE' | 'MISSED' | 'SKIPPED' | 'UPCOMING';
export interface SipInstalment { dueDate: string; expectedAmount: number; status: InstalmentStatus; transactionId?: number; paidOn?: string; paidAmount?: number }
export interface SipPlan {
  id: number; familyMemberId: number; memberName: string; accountId: number; accountName: string; instrumentId: number; instrumentName: string;
  mutualFund: boolean; amount: number; currentAmount: number; frequency: SipFrequency; dayOfMonth?: number; dayOfWeek?: number; startDate: string;
  endDate?: string; stepUpPct?: number; status: SipStatus; notes?: string; pausedSince?: string; monthlyEquivalent: number; nextDue?: SipInstalment;
  paid: number; missed: number; skipped: number; dueNow: number; investedThroughPlan: number; holdingCost?: number; holdingValue?: number;
  holdingGain?: number; recent: SipInstalment[]; upcoming: SipInstalment[];
}
export interface SipDueItem { planId: number; instrumentName: string; memberName: string; dueDate: string; amount: number; status: InstalmentStatus }
export interface SipSuggestion {
  familyMemberId: number; memberName: string; accountId: number; accountName: string; instrumentId: number; instrumentName: string; amount: number;
  dayOfMonth: number; firstPurchase: string; lastPurchase: string; purchases: number; stillRunning: boolean;
}
export interface SipOverview {
  monthlyCommitment: number; activePlans: number; pausedPlans: number; missedLast12Months: number; dueSoon: SipDueItem[]; attention: SipDueItem[];
  plans: SipPlan[]; suggestions: SipSuggestion[]; notes: string[];
}

// ---- Net worth (Phase 7) ----
export type NwKind = 'ASSET' | 'LIABILITY';
export const NW_ASSET_CATEGORIES = ['FIXED_DEPOSIT', 'RECURRING_DEPOSIT', 'BANK_BALANCE', 'PHYSICAL_GOLD', 'SOVEREIGN_GOLD_BOND', 'BOND', 'PPF', 'EPF', 'NPS',
  'REAL_ESTATE', 'INSURANCE', 'CRYPTO', 'CASH', 'OTHER_ASSET'] as const;
export const NW_LIABILITY_CATEGORIES = ['HOME_LOAN', 'PERSONAL_LOAN', 'VEHICLE_LOAN', 'EDUCATION_LOAN', 'CREDIT_CARD', 'OTHER_LIABILITY'] as const;
export type NwCategory = (typeof NW_ASSET_CATEGORIES)[number] | (typeof NW_LIABILITY_CATEGORIES)[number];
export type NwCompounding = 'SIMPLE' | 'MONTHLY' | 'QUARTERLY' | 'HALF_YEARLY' | 'YEARLY';
export type NwState = 'VALUED' | 'MATURED' | 'CLOSED' | 'NOT_VALUED' | 'NOT_STARTED';
export interface NwItem {
  id: number; familyMemberId: number; memberName: string; kind: NwKind; category: NwCategory; categoryLabel: string; name: string; institution?: string;
  ownershipPct: number; principal?: number; interestRatePct?: number; startDate?: string; maturityDate?: string; compounding?: NwCompounding; emi?: number;
  closedOn?: string; notes?: string; state: NwState; value?: number; familyShare?: number; valueAsOf?: string; source?: string; stale: boolean;
}
export interface NwValue { id: number; asOf: string; amount: number; source: 'MANUAL' | 'STATEMENT'; note?: string; recordedAt: string }
export interface NwLine { key: string; label: string; kind: NwKind; amount?: number; items: number; notValued: number }
export interface NwMemberLine { memberId: number; memberName: string; investments: number; otherAssets: number; liabilities: number; netWorth: number }
export interface NwPoint { date: string; investments: number; otherAssets: number; liabilities: number; netWorth: number; complete: boolean }
export interface NetWorth {
  asOf: string; investments: number; investmentsComplete: boolean; unpricedHoldings: number; otherAssets: number; totalAssets: number; liabilities: number;
  netWorth: number; notValued: number; stale: number; assets: NwLine[]; liabilityLines: NwLine[]; byMember: NwMemberLine[]; items: NwItem[];
  history: NwPoint[]; historyUpdating: boolean; notes: string[];
}

// ---- Watchlists and notifications (Phase 7) ----
export type AlertKind = 'PRICE_ABOVE' | 'PRICE_BELOW' | 'DAY_MOVE_UP' | 'DAY_MOVE_DOWN' | 'DAY_MOVE';
export interface PriceAlertView {
  id: number; kind: AlertKind; threshold: number; active: boolean; note?: string; description: string; lastTriggeredAt?: string;
  lastTriggeredPrice?: number; lastTriggeredPriceDate?: string; triggerCount: number;
}
export interface WatchItem {
  id: number; instrumentId: number; name: string; symbol?: string; exchange?: string; schemeCode?: string; assetType: AssetType; currency?: string;
  notes?: string; addedOn: string; addedPrice?: number; addedPriceDate?: string; price?: number; priceDate?: string; quality: DataQuality; provider?: string;
  dayChange?: number; dayChangePct?: number; returns: Record<string, number>; sinceAddedPct?: number; historyFrom?: string; alerts: PriceAlertView[];
}
export interface WatchlistView { id: number; name: string; notes?: string; activeAlerts: number; items: WatchItem[] }
export interface WatchlistOverview { watchlists: WatchlistView[]; notes: string[] }
export type NotificationType = 'PRICE_ALERT' | 'STOCK_MOVEMENT' | 'PORTFOLIO_MOVEMENT' | 'DAILY_SUMMARY' | 'NAV_UPDATE' | 'UPCOMING_SIP'
  | 'MISSING_MARKET_DATA' | 'PROVIDER_FAILURE' | 'IMPORT_COMPLETED' | 'TOPUP_SIGNAL' | 'ALLOCATION_DRIFT' | 'TAX_HARVEST' | 'GOAL_BEHIND' | 'MONTHLY_SUMMARY';
export interface MonthlySummary { month: string; asOf: string; text: string; netWorth: number; netWorthChange?: number; sipsPaid: number; sipsMissed: number;
  maturing: { name: string; memberName: string; maturityDate: string; value?: number }[]; goalsOnTrack: number; goalsBehind: number; mixOff: string[] }
export interface AppNotification { id: number; type: NotificationType; title: string; body?: string; link?: string; createdAt: string; readAt?: string; emailed: boolean }
export interface NotificationPreference {
  type: NotificationType; label: string; description: string; inApp: boolean; email: boolean; threshold?: number; thresholdUnit?: string; defaultThreshold?: number;
}
export interface NotificationChannel { channel: 'IN_APP' | 'EMAIL' | 'WHATSAPP'; available: boolean; detail: string }
export interface NotificationSettings { preferences: NotificationPreference[]; channels: NotificationChannel[] }
export interface Inbox { unread: number; items: AppNotification[] }

// ---- Documents (Phase 7) ----
export const DOCUMENT_CATEGORIES = ['CONTRACT_NOTE', 'MF_STATEMENT', 'CAS', 'CAPITAL_GAINS', 'DIVIDEND', 'ACCOUNT_STATEMENT', 'TAX', 'OTHER'] as const;
export type DocumentCategory = (typeof DOCUMENT_CATEGORIES)[number];
export interface DocumentView {
  id: number; familyMemberId: number; memberName: string; accountId?: number; accountName?: string; instrumentId?: number; instrumentName?: string;
  category: DocumentCategory; title: string; documentDate?: string; notes?: string; originalFilename: string; fileType: 'PDF' | 'XLSX' | 'XLS' | 'CSV';
  sizeBytes: number; sha256: string; uploadedAt: string; canEdit: boolean;
}
export interface DocumentStatus { available: boolean; problem?: string; maxFileBytes: number; allowedTypes: string[] }

// ---- Lumpsum Check (index-fund top-up signals) ----
export type TrackedIndex = 'NIFTY_50' | 'SENSEX' | 'NIFTY_BANK';
export type TopupStatus = 'OK' | 'OLD' | 'NOT_TODAY' | 'MISSING' | 'NOT_CONFIGURED';
export interface TopupSignal {
  ruleId: number; fundId: number; fundName: string; referenceKind: 'INDEX' | 'ETF'; indexCode?: TrackedIndex; etfId?: number;
  referenceLabel: string; dropPct: number; active: boolean; changePct?: number; lastPrice?: number; quotedAt?: string;
  status: TopupStatus; meetsRule: boolean; note?: string;
}
export interface TopupOverview {
  pricesConfigured: boolean; problem?: string; today: string; signals: TopupSignal[];
  indices: { code: TrackedIndex; label: string }[]; notes: string[];
}

// ---- Insights ----
export interface Disclosure { id: number; instrumentId: number; fundName: string; asOf: string; fileName: string; lines: number; totalWeight: number; uploadedAt: string; stale: boolean }
export interface DisclosureUpload { disclosure: Disclosure; warnings: string[] }
export interface ExposureRow { key: string; name: string; isin?: string; sector?: string; value: number; pctOfLookedThrough: number; sources: { via: string; value: number }[] }
export interface ExposureView {
  asOf: string; coveragePct?: number; notes: string[];
  result: { lookedThroughValue: number; totalValue: number; exposures: ExposureRow[]; sectors: { sector: string; value: number; pct: number }[];
    notLookedThrough: { instrumentId: number; name: string; value: number; reason: string }[] };
}
export interface OverlapView {
  funds: Disclosure[]; notes: string[];
  pairs: { fundA: number; nameA: string; fundB: number; nameB: string; overlap: { overlapPct: number; commonHoldings: number; top: { name: string; weightA: number; weightB: number }[] } }[];
}

export interface TaxResult {
  realizedEquityLtcg: number; realizedEquityStcg: number; realizedOtherGains: number; exemption: number; exemptionLeft: number;
  suggestions: { holdingId: number; name: string; units: number; saleValue: number; gain: number; lots: number; note?: string }[];
  harvestedGain: number; taxAvoidedUpTo: number; longTermGainAvailable: number;
  losses: { holdingId: number; name: string; loss: number; firstLotTerm: string }[]; lossesAvailable: number; flags: string[];
}
export interface TaxView { financialYear: string; asOf: string; members: { memberId: number; memberName: string; result: TaxResult }[]; notes: string[] }

export const ASSET_CLASSES = ['EQUITY', 'DEBT', 'HYBRID', 'GOLD', 'REAL_ESTATE', 'CASH', 'OTHER'] as const;
export type AssetClass = (typeof ASSET_CLASSES)[number];
export interface AllocationTarget { assetClass: AssetClass; targetPct: number; bandPct: number }
export interface AllocationRow {
  assetClass: AssetClass; value: number; pct: number; targetPct?: number; bandPct?: number; driftPct?: number;
  status: 'IN_BAND' | 'OVER' | 'UNDER' | 'NO_TARGET'; toTarget?: number; fromNewMoney?: number;
}
export interface AllocationView {
  plan: { total: number; newMoney: number; rows: AllocationRow[]; rebalanceNeeded: boolean };
  targets: AllocationTarget[]; contents: Partial<Record<AssetClass, string[]>>; notes: string[];
}

export interface FundCost {
  instrumentId: number; name: string; plan: 'DIRECT' | 'REGULAR' | 'UNKNOWN'; value: number; expenseRatioPct?: number; directExpenseRatioPct?: number;
  annualCost?: number; extraPerYear?: number; extraOverYears?: number;
}
export interface CostView {
  funds: FundCost[]; totalValue: number; totalAnnualCost: number; weightedTerPct?: number; regularValue: number; extraOverYears: number; years: number;
  assumedReturnPct: number; missingTer: number; notes: string[];
}

export type GoalLinkKind = 'HOLDING' | 'NET_WORTH' | 'SIP';
export interface GoalLink { kind: GoalLinkKind; refId: number; label: string; sharePct: number; value?: number; monthly?: number; note?: string }
export interface GoalProjection {
  months: number; targetFuture: number; corpus: number; projected: number; shortfall: number; extraMonthlySip: number; lumpsumToday: number;
  fundedPct: number; status: 'ON_TRACK' | 'BEHIND' | 'DUE' | 'NO_INVESTMENTS';
}
export interface Goal {
  id: number; name: string; targetAmount: number; targetDate: string; inflationPct: number; expectedReturnPct: number; notes?: string;
  links: GoalLink[]; projection: GoalProjection;
}
export interface GoalsOverview { goals: Goal[]; notes: string[] }

export interface RiskMetrics {
  from?: string; to?: string; points: number; return1yPct?: number; cagr3yPct?: number; volatility1yPct?: number; maxDrawdown1yPct?: number;
  drawdownPeak?: string; drawdownTrough?: string; rolling1y?: { periods: number; minPct: number; medianPct: number; maxPct: number; positivePct: number };
  beta1y?: number; reliable: boolean; note?: string;
}
export interface RiskView {
  benchmarkName?: string; benchmark?: RiskMetrics; weightedReturn1yPct?: number; weightedCoveragePct?: number; notes: string[];
  holdings: { instrumentId: number; name: string; value: number; weightPct: number; metrics: RiskMetrics; excess1yPct?: number }[];
}
