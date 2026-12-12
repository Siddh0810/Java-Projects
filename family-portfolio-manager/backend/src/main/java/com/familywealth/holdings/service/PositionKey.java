package com.familywealth.holdings.service;

/** A position is one instrument held by one family member in one account. */
public record PositionKey(long memberId, long accountId, long instrumentId) implements Comparable<PositionKey> {
    /** Stable 64-bit key for pg_advisory_xact_lock; collisions only cause extra serialization. */
    public long lockKey() {
        return (memberId * 1_000_003L + accountId) * 1_000_033L + instrumentId;
    }

    @Override
    public int compareTo(PositionKey o) {
        int c = Long.compare(memberId, o.memberId);
        if (c != 0) return c;
        c = Long.compare(accountId, o.accountId);
        return c != 0 ? c : Long.compare(instrumentId, o.instrumentId);
    }
}
