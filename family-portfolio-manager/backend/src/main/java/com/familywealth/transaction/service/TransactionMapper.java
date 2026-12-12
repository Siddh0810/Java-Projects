package com.familywealth.transaction.service;

import com.familywealth.instrument.Instrument;
import com.familywealth.transaction.dto.TransactionDtos.TransactionView;
import com.familywealth.transaction.entity.LedgerTransaction;

import java.util.Map;

public final class TransactionMapper {
    private TransactionMapper() {}

    public static TransactionView view(LedgerTransaction t, Map<Long, Instrument> instruments) {
        Instrument i = t.getInstrumentId() == null ? null : instruments.get(t.getInstrumentId());
        return new TransactionView(t.getId(), t.getFamilyMemberId(), t.getAccountId(), t.getInstrumentId(),
                i == null ? null : i.getName(), i == null ? null : i.getSymbol() != null ? i.getSymbol() : i.getSchemeCode(),
                t.getAssetType(), t.getType(), t.getLeg(), t.getTradeDate(), t.getSettlementDate(), t.getQuantity(), t.getPrice(),
                t.getGrossAmount(), t.getCharges(), t.getTaxes(), t.getNetAmount(), t.getCurrency(), t.getFxRate(),
                t.getRatioFrom(), t.getRatioTo(), t.getCostApportionPct(), t.getLinkedTransactionId(), t.getSource(),
                t.getExternalReference(), t.getNotes(), t.getStatus(), t.getSupersedesId(), t.getStatusReason(),
                t.getCreatedBy(), t.getCreatedAt(), t.getUpdatedAt());
    }
}
