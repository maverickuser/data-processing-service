package com.bondplatform.dataprocessing.screener.domain;

import java.math.BigDecimal;
import java.time.DateTimeException;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;

/**
 * What the schedule check did to one bond's payments (LLD section 28.4, decision 0038): either the
 * adjustments that repaired them or the one mismatch that refused them. Stored as {@code
 * security_yields.schedule_repair}.
 *
 * @param frequency the payments a year of the bond's terms: 1, 2, 4 or 12
 * @param adjustments the repaired coupons; empty exactly when there is a mismatch
 * @param mismatch why the schedule was refused, or {@code null} for a repair
 */
public record ScheduleRepair(
    int frequency, List<Adjustment> adjustments, @Nullable Mismatch mismatch) {

  private static final Set<Integer> FREQUENCIES = Set.of(1, 2, 4, 12);

  /** A plain decimal, short enough that no value expands without bound. */
  private static final Pattern PLAIN_DECIMAL = Pattern.compile("-?\\d{1,30}(\\.\\d{1,30})?");

  /**
   * Checks that the value holds exactly one of the two outcomes.
   *
   * @throws IllegalArgumentException if it holds both or neither, or the frequency is unknown
   */
  public ScheduleRepair {
    adjustments = List.copyOf(adjustments);
    if (!FREQUENCIES.contains(frequency)) {
      throw new IllegalArgumentException("Unknown payment frequency");
    }
    if (adjustments.isEmpty() == (mismatch == null)) {
      throw new IllegalArgumentException("A repair has adjustments or one mismatch");
    }
  }

  /** Why a coupon was added or corrected. */
  public enum AdjustmentCode {
    FINAL_COUPON_ADDED,
    MISSING_COUPON_ADDED,
    FINAL_COUPON_PRORATED
  }

  /** Why a schedule was refused. */
  public enum MismatchCode {
    COUPON_AMOUNT,
    PAYMENT_DATES,
    LONG_PERIOD,
    RATE_NOT_SINGLE,
    RATE_NOT_CONFIRMED,
    NO_RECORD_DATE
  }

  /**
   * One coupon of one bond that the repair added or corrected.
   *
   * @param dueDate the coupon's due date
   * @param code why
   * @param published the coupon NSDL published, or {@code null} when it published none
   * @param coupon the coupon used
   * @param recordDate the record date, or {@code null}
   * @param periodStart the start of the coupon period, or {@code null}
   * @param days the days of the period
   * @param rate the yearly rate of the terms, in percent
   */
  public record Adjustment(
      LocalDate dueDate,
      AdjustmentCode code,
      @Nullable BigDecimal published,
      BigDecimal coupon,
      @Nullable LocalDate recordDate,
      @Nullable LocalDate periodStart,
      int days,
      BigDecimal rate) {

    /**
     * Checks that the values its text names are there.
     *
     * @throws IllegalArgumentException if one is missing
     */
    public Adjustment {
      if ((code == AdjustmentCode.FINAL_COUPON_ADDED && periodStart == null)
          || (code == AdjustmentCode.FINAL_COUPON_PRORATED && published == null)) {
        throw new IllegalArgumentException("An adjustment lacks a value of its text");
      }
    }
  }

  /**
   * The earliest payment that does not fit the terms.
   *
   * @param code why
   * @param dueDate its due date
   * @param published the published coupon, or {@code null}
   * @param expected the coupon of the terms, or {@code null}
   */
  public record Mismatch(
      MismatchCode code,
      LocalDate dueDate,
      @Nullable BigDecimal published,
      @Nullable BigDecimal expected) {

    /**
     * Checks that the values its text names are there.
     *
     * @throws IllegalArgumentException if one is missing
     */
    public Mismatch {
      if (code == MismatchCode.COUPON_AMOUNT && published == null) {
        throw new IllegalArgumentException("A mismatch lacks a value of its text");
      }
    }
  }

  /**
   * Returns the value as the JSON object that is stored: amounts and rates are strings holding the
   * exact plain decimal, dates are ISO strings.
   *
   * @return the object's members, of strings, integers, lists and maps only
   */
  public Map<String, Object> toStored() {
    Map<String, Object> stored = new LinkedHashMap<>();
    stored.put("frequency", frequency);
    if (mismatch == null) {
      stored.put("adjustments", adjustments.stream().map(ScheduleRepair::stored).toList());
    } else {
      Map<String, Object> refused = new LinkedHashMap<>();
      refused.put("code", mismatch.code().name());
      refused.put("dueDate", mismatch.dueDate().toString());
      refused.put("published", plain(mismatch.published()));
      refused.put("expected", plain(mismatch.expected()));
      stored.put("mismatch", refused);
    }
    return stored;
  }

  /**
   * Reads a stored JSON object back.
   *
   * @param stored the object's members, as {@link #toStored} writes them
   * @return the value, its amounts exact
   * @throws IllegalArgumentException if a member is missing or of the wrong type, or a code is
   *     unknown
   */
  public static ScheduleRepair fromStored(Map<?, ?> stored) {
    try {
      List<Adjustment> adjustments = new ArrayList<>();
      if (stored.get("adjustments") instanceof List<?> entries) {
        for (Object entry : entries) {
          Map<?, ?> members = object(entry);
          adjustments.add(
              new Adjustment(
                  requiredDate(members, "dueDate"),
                  AdjustmentCode.valueOf(requiredText(members, "code")),
                  decimal(members, "published"),
                  Objects.requireNonNull(decimal(members, "coupon")),
                  date(members, "recordDate"),
                  date(members, "periodStart"),
                  integer(members, "days"),
                  Objects.requireNonNull(decimal(members, "rate"))));
        }
      }
      Mismatch mismatch = null;
      if (stored.get("mismatch") != null) {
        Map<?, ?> members = object(stored.get("mismatch"));
        mismatch =
            new Mismatch(
                MismatchCode.valueOf(requiredText(members, "code")),
                requiredDate(members, "dueDate"),
                decimal(members, "published"),
                decimal(members, "expected"));
      }
      return new ScheduleRepair(integer(stored, "frequency"), adjustments, mismatch);
    } catch (NullPointerException | DateTimeException e) {
      throw new IllegalArgumentException("Unreadable schedule repair", e);
    }
  }

  private static Map<String, Object> stored(Adjustment adjustment) {
    Map<String, Object> members = new LinkedHashMap<>();
    members.put("dueDate", adjustment.dueDate().toString());
    members.put("code", adjustment.code().name());
    members.put("published", plain(adjustment.published()));
    members.put("coupon", plain(adjustment.coupon()));
    members.put("recordDate", Objects.toString(adjustment.recordDate(), null));
    members.put("periodStart", Objects.toString(adjustment.periodStart(), null));
    members.put("days", adjustment.days());
    members.put("rate", plain(adjustment.rate()));
    return members;
  }

  private static @Nullable String plain(@Nullable BigDecimal value) {
    return value == null ? null : value.toPlainString();
  }

  private static Map<?, ?> object(@Nullable Object value) {
    if (value instanceof Map<?, ?> members) {
      return members;
    }
    throw new IllegalArgumentException("Not an object");
  }

  private static @Nullable String text(Map<?, ?> members, String name) {
    Object value = members.get(name);
    if (value == null || value instanceof String) {
      return (String) value;
    }
    throw new IllegalArgumentException("Not a string: " + name);
  }

  private static String requiredText(Map<?, ?> members, String name) {
    return Objects.requireNonNull(text(members, name), name);
  }

  private static int integer(Map<?, ?> members, String name) {
    if (members.get(name) instanceof Integer value) {
      return value;
    }
    throw new IllegalArgumentException("Not an integer: " + name);
  }

  private static @Nullable BigDecimal decimal(Map<?, ?> members, String name) {
    String value = text(members, name);
    if (value == null) {
      return null;
    }
    if (!PLAIN_DECIMAL.matcher(value).matches()) {
      throw new IllegalArgumentException("Not a plain decimal: " + name);
    }
    return new BigDecimal(value);
  }

  private static @Nullable LocalDate date(Map<?, ?> members, String name) {
    String value = text(members, name);
    return value == null ? null : LocalDate.parse(value);
  }

  private static LocalDate requiredDate(Map<?, ?> members, String name) {
    return LocalDate.parse(requiredText(members, name));
  }
}
