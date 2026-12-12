package com.familywealth.holdings.engine;

import java.math.BigDecimal;
import java.time.LocalDate;

/**
 * Cost basis carried from one position to another by a linked movement (transfer between family
 * members, merger, demerger). Acquisition date and cost are preserved, so no P&L is realized.
 * For demergers {@code quantity} is the parent quantity used only as an allocation weight.
 */
public record CarriedLot(LocalDate acquiredOn, BigDecimal quantity, BigDecimal cost, BigDecimal costBase,
                         long originTransactionId) {}
