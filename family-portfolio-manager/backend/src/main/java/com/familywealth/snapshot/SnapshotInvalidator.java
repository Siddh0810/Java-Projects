package com.familywealth.snapshot;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;

/**
 * Records that stored daily values are out of date from a given day: called in the same database
 * transaction as the ledger or price change, so the mark commits (or rolls back) with it. Marks only
 * ever move earlier until the rebuild job clears them.
 */
@Component
public class SnapshotInvalidator {
    private static final String UPSERT = """
            insert into snapshot_dirty (family_member_id, from_date, marked_at) values (?, ?, now())
            on conflict (family_member_id) do update set from_date = least(snapshot_dirty.from_date, excluded.from_date), marked_at = now()""";

    private final JdbcTemplate jdbc;

    public SnapshotInvalidator(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Transactional
    public void member(Long memberId, LocalDate from) {
        if (memberId != null && from != null) jdbc.update(UPSERT, memberId, from);
    }

    /** A price or exchange rate changed: every member's values from that day may change. */
    @Transactional
    public void everyone(LocalDate from) {
        if (from == null) return;
        jdbc.update("""
                insert into snapshot_dirty (family_member_id, from_date, marked_at)
                select id, ?, now() from family_members where deleted_at is null
                on conflict (family_member_id) do update set from_date = least(snapshot_dirty.from_date, excluded.from_date), marked_at = now()""", from);
    }
}
