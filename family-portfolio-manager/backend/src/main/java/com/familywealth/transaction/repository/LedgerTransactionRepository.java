package com.familywealth.transaction.repository;

import com.familywealth.transaction.entity.LedgerTransaction;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Query;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

public interface LedgerTransactionRepository extends JpaRepository<LedgerTransaction, Long>, JpaSpecificationExecutor<LedgerTransaction> {

    @Query("""
            select t from LedgerTransaction t
            where t.familyMemberId = ?1 and t.accountId = ?2 and t.instrumentId = ?3 and t.status = 'ACTIVE'""")
    List<LedgerTransaction> findActiveForPosition(Long memberId, Long accountId, Long instrumentId);

    @Query("select t from LedgerTransaction t where t.linkedTransactionId in ?1 and t.status = 'ACTIVE'")
    List<LedgerTransaction> findActiveLinkedTo(Collection<Long> outTransactionIds);

    Optional<LedgerTransaction> findByIdempotencyKey(String key);

    @Query("""
            select t from LedgerTransaction t where t.accountId = ?1 and t.source = ?2 and t.externalReference = ?3
            and t.status = 'ACTIVE'""")
    Optional<LedgerTransaction> findActiveByExternalRef(Long accountId, com.familywealth.transaction.domain.TransactionSource source, String ref);

    /** Correction chain: every version that this transaction replaced, newest first. */
    @Query(value = """
            with recursive chain as (
              select * from ledger_transactions where id = ?1
              union all
              select t.* from ledger_transactions t join chain c on t.id = c.supersedes_id
            ) select * from chain order by id desc""", nativeQuery = true)
    List<LedgerTransaction> findVersionChain(Long id);

    @Query("select distinct t.familyMemberId, t.accountId, t.instrumentId from LedgerTransaction t where t.instrumentId is not null and t.status = 'ACTIVE'")
    List<Object[]> findAllActivePositionKeys();

    /** Exact duplicate check for imports: the same broker/statement reference, whatever the source. */
    @Query("select t from LedgerTransaction t where t.accountId = ?1 and t.externalReference = ?2 and t.status = 'ACTIVE'")
    List<LedgerTransaction> findActiveByAccountAndExternalRef(Long accountId, String ref);

    /** Candidates for fuzzy duplicate detection (same position, type and date). */
    @Query("""
            select t from LedgerTransaction t
            where t.familyMemberId = ?1 and t.accountId = ?2 and t.instrumentId = ?3 and t.type = ?4
              and t.tradeDate = ?5 and t.status = 'ACTIVE'""")
    List<LedgerTransaction> findActiveSimilar(Long memberId, Long accountId, Long instrumentId,
                                              com.familywealth.transaction.domain.TransactionType type, java.time.LocalDate tradeDate);

    @Query("""
            select t from LedgerTransaction t where t.status = 'ACTIVE' and t.importRecordId in
              (select r.id from ImportRecord r where r.importJobId = ?1)""")
    List<LedgerTransaction> findActiveByImportJob(Long jobId);

    /**
     * Account-level P&amp;L entries (no instrument): fees/taxes charged to the account and dividends
     * received into it. Rows: memberId, type, tradeDate, gross, taxes, net, fxRate.
     */
    @Query("""
            select t.familyMemberId, t.type, t.tradeDate, t.grossAmount, t.taxes, t.netAmount, t.fxRate from LedgerTransaction t
            where t.instrumentId is null and t.status = 'ACTIVE' and t.familyMemberId in ?1
              and t.type in ?2
            order by t.tradeDate""")
    List<Object[]> findAccountLevel(Collection<Long> memberIds, Collection<com.familywealth.transaction.domain.TransactionType> types);

    /** Account-level P&amp;L entries: fees and taxes charged to the account, dividends received into it. */
    default List<Object[]> findAccountLevelPnl(Collection<Long> memberIds) {
        if (memberIds.isEmpty()) return List.of();
        return findAccountLevel(memberIds, List.of(com.familywealth.transaction.domain.TransactionType.FEES,
                com.familywealth.transaction.domain.TransactionType.TAX, com.familywealth.transaction.domain.TransactionType.DIVIDEND_RECEIPT));
    }

    @Query("select min(t.tradeDate) from LedgerTransaction t where t.familyMemberId = ?1 and t.status = 'ACTIVE'")
    java.time.LocalDate findFirstTradeDate(Long memberId);

    /** Rows: instrumentId, first trade date — every instrument the ledger has ever held. */
    @Query("select t.instrumentId, min(t.tradeDate) from LedgerTransaction t where t.instrumentId is not null and t.status = 'ACTIVE' group by t.instrumentId")
    List<Object[]> findFirstTradeDatePerInstrument();

    /** Active transactions of a type whose notes start with a marker (e.g. import placeholders for demerger shares). */
    @Query("select t from LedgerTransaction t where t.status = 'ACTIVE' and t.type = ?1 and t.notes like ?2 order by t.tradeDate, t.id")
    List<LedgerTransaction> findActiveByTypeAndNotesLike(com.familywealth.transaction.domain.TransactionType type, String notesPattern);

    @Query("select count(t) from LedgerTransaction t where t.familyMemberId = ?1 and t.accountId = ?2 and t.instrumentId = ?3 and t.type = ?4 and t.leg = ?5 and t.status = 'ACTIVE'")
    long countActive(Long memberId, Long accountId, Long instrumentId, com.familywealth.transaction.domain.TransactionType type,
                     com.familywealth.transaction.domain.Leg leg);

    default boolean existsActiveDemergerIn(Long memberId, Long accountId, Long instrumentId) {
        return countActive(memberId, accountId, instrumentId, com.familywealth.transaction.domain.TransactionType.DEMERGER,
                com.familywealth.transaction.domain.Leg.IN) > 0;
    }

    @Query("select t from LedgerTransaction t where t.familyMemberId in ?1 and t.status = 'ACTIVE' order by t.tradeDate, t.id")
    List<LedgerTransaction> findActiveByMembers(Collection<Long> memberIds);
}
