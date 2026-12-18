package com.bondplatform.dataprocessing.screener.domain;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import org.jspecify.annotations.Nullable;

/**
 * One cash flow of NSDL's scheduled list ({@code source_category = 'SCHEDULE'}), its values as
 * stored (LLD section 20.12, decision 0014). Its amount is the payment on one bond.
 *
 * @param eventType the {@code event_type} as stored, such as {@code Interest} or {@code Partial
 *     Redemption}
 * @param dueDate the {@code due_date}, or {@code null}
 * @param amount the {@code amount_payable} of one bond in rupees, or {@code null}
 * @param newFaceValue the face value after a partial redemption, or {@code null}
 * @param firstRecordedAt when the entry was first stored
 */
public record StoredCashFlow(
    @Nullable String eventType,
    @Nullable LocalDate dueDate,
    @Nullable BigDecimal amount,
    @Nullable BigDecimal newFaceValue,
    Instant firstRecordedAt) {}
