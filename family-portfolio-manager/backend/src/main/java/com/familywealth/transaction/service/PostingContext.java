package com.familywealth.transaction.service;

import com.familywealth.transaction.domain.TransactionSource;

/**
 * Where a transaction came from. Manual entry and every importer (CSV, Excel, CAS, broker) call the
 * same {@link TransactionProcessingService#post} with a different context: there is exactly one
 * processing path.
 */
public record PostingContext(TransactionSource source, String idempotencyKey, Long importRecordId) {
    public static PostingContext manual(String idempotencyKey) {
        return new PostingContext(TransactionSource.MANUAL, idempotencyKey, null);
    }
}
