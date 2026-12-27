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
 * What was done to one bond's payments (LLD sections 28.4 and 30.4, decisions 0038 and 0040): the
 * adjustments that repaired them, or the one mismatch that refused them, or the repayment the
 * interest proves; and how NSDL's amounts for several bonds are read for one (decision 0034), alone
 * or with adjustments. Stored as {@code security_yields.schedule_repair}.
 *
 * @param frequency the payments a year of the bond's terms: 1, 2, 4 or 12; 0 when only {@code
 *     perBond} is held, which reads no terms
 * @param adjustments the repaired coupons; empty for a mismatch or a repayment
 * @param mismatch why the schedule was refused, or {@code null}
 * @param repayment the derived repayment of the face value, or {@code null}
 * @param perBond how amounts for several bonds are read for one, or {@code null}
 */
public record ScheduleRepair(
    int frequency,
    List<Adjustment> adjustments,
    @Nullable Mismatch mismatch,
    @Nullable Repayment repayment,
    @Nullable PerBond perBond) {

  private static final Set<Integer> FREQUENCIES = Set.of(1, 2, 4, 12);

  /** A plain decimal, short enough that no value expands without bound. */
  private static final Pattern PLAIN_DECIMAL = Pattern.compile("-?\\d{1,30}(\\.\\d{1,30})?");

  /**
   * Checks the outcomes held: a mismatch or a repayment alone, else adjustments, a per-bond reading
   * or both.
   *
   * @throws IllegalArgumentException if it holds none or ones that exclude each other, or the
   *     frequency is unknown
   */
  public ScheduleRepair {
    adjustments = List.copyOf(adjustments);
    boolean termsRead = !adjustments.isEmpty() || mismatch != null || repayment != null;
    if (termsRead ? !FREQUENCIES.contains(frequency) : frequency != 0) {
      throw new IllegalArgumentException("Unknown payment frequency");
    }
    int alone = (mismatch == null ? 0 : 1) + (repayment == null ? 0 : 1);
    boolean others = !adjustments.isEmpty() || perBond != null;
    if (alone > 1 || (alone == 1) == others) {
      throw new IllegalArgumentException("A repair has one outcome, or adjustments per bond");
    }
  }

  /** A value of the schedule check or of a derived repayment, without a per-bond reading. */
  public ScheduleRepair(
      int frequency,
      List<Adjustment> adjustments,
      @Nullable Mismatch mismatch,
      @Nullable Repayment repayment) {
    this(frequency, adjustments, mismatch, repayment, null);
  }

  /**
   * A value of the schedule check: adjustments or one mismatch, no repayment.
   *
   * @param frequency the payments a year of the bond's terms
   * @param adjustments the repaired coupons
   * @param mismatch why the schedule was refused, or {@code null}
   */
  public ScheduleRepair(int frequency, List<Adjustment> adjustments, @Nullable Mismatch mismatch) {
    this(frequency, adjustments, mismatch, null, null);
  }

  /** How NSDL lists amounts for more than one bond (decision 0034, LLD section 24.3 step 5.0). */
  public enum PerBondCode {
    /** The one redemption is for several bonds; the interest is for one. */
    REDEMPTION_PER_BOND,
    /** Every amount is for the same number of bonds. */
    AMOUNTS_PER_BOND
  }

  /**
   * Amounts the yield reads for one bond.
   *
   * @param code which amounts are for several bonds
   * @param units the number of bonds they cover, a whole number above 1
   * @param principal the face value of one bond
   * @param rate the yearly rate the interest was checked against, in percent
   * @param dueDate the redemption's date for {@code REDEMPTION_PER_BOND}, else {@code null}
   * @param published NSDL's redemption amount for {@code REDEMPTION_PER_BOND}, else {@code null}
   * @param moved the stored redemption entries NSDL has since moved, which the yield did not count
   */
  public record PerBond(
      PerBondCode code,
      BigDecimal units,
      BigDecimal principal,
      BigDecimal rate,
      @Nullable LocalDate dueDate,
      @Nullable BigDecimal published,
      List<Moved> moved) {

    /**
     * Checks that the values its texts name are there.
     *
     * @throws IllegalArgumentException if one is missing or out of range
     */
    public PerBond {
      moved = List.copyOf(moved);
      if (principal.signum() <= 0
          || units.compareTo(BigDecimal.ONE) <= 0
          || units.stripTrailingZeros().scale() > 0
          || (code == PerBondCode.REDEMPTION_PER_BOND && (dueDate == null || published == null))) {
        throw new IllegalArgumentException("A per-bond reading lacks a value of its text");
      }
    }
  }

  /**
   * A stored redemption entry that a later one moved.
   *
   * @param dueDate the old entry's due date
   * @param kind the old entry's kind
   */
  public record Moved(LocalDate dueDate, PaymentKind kind) {}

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

  /** Where the interest shows the repayment to be (LLD section 30.2). */
  public enum RepaymentCode {
    /** N1: the face value is repaid at maturity and NSDL does not publish it. */
    PRINCIPAL_AT_MATURITY,
    /** N2: the last interest payment holds the principal and its coupon. */
    PRINCIPAL_IN_INTEREST
  }

  /**
   * The repayment of the face value of one bond that the published interest proves.
   *
   * @param dueDate the date it is repaid
   * @param code where the interest shows it
   * @param principal the face value repaid
   * @param published the amount NSDL published: for N1 on the repayment row, for N2 the last
   *     interest payment; {@code null} when it published none
   * @param rate the yearly rate of the terms, in percent
   */
  public record Repayment(
      LocalDate dueDate,
      RepaymentCode code,
      BigDecimal principal,
      @Nullable BigDecimal published,
      BigDecimal rate) {

    /**
     * Checks that the amounts can be shown.
     *
     * @throws IllegalArgumentException if the principal is not above 0, or an N2 repayment has no
     *     published amount above it
     */
    public Repayment {
      if (principal.signum() <= 0
          || (code == RepaymentCode.PRINCIPAL_IN_INTEREST
              && (published == null || published.compareTo(principal) <= 0))) {
        throw new IllegalArgumentException("A repayment's amounts do not agree");
      }
    }

    /**
     * Whether NSDL listed this repayment itself: an N1 amount within ₹1 of the face value (LLD
     * section 30.2), so no text may say it published none.
     *
     * @return whether the published amount is the repayment
     */
    public boolean listsRepayment() {
      return code == RepaymentCode.PRINCIPAL_AT_MATURITY
          && published != null
          && published.subtract(principal).abs().compareTo(BigDecimal.ONE) <= 0;
    }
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
    if (perBond != null) {
      stored.put("perBond", stored(perBond));
    }
    if (repayment != null) {
      stored.put("repayment", stored(repayment));
    } else if (!adjustments.isEmpty()) {
      stored.put("adjustments", adjustments.stream().map(ScheduleRepair::stored).toList());
    } else if (mismatch != null) {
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
      Repayment repayment = null;
      if (stored.get("repayment") != null) {
        Map<?, ?> members = object(stored.get("repayment"));
        repayment =
            new Repayment(
                requiredDate(members, "dueDate"),
                RepaymentCode.valueOf(requiredText(members, "code")),
                Objects.requireNonNull(decimal(members, "principal")),
                decimal(members, "published"),
                Objects.requireNonNull(decimal(members, "rate")));
      }
      PerBond perBond = null;
      if (stored.get("perBond") != null) {
        Map<?, ?> members = object(stored.get("perBond"));
        perBond =
            new PerBond(
                PerBondCode.valueOf(requiredText(members, "code")),
                Objects.requireNonNull(decimal(members, "units")),
                Objects.requireNonNull(decimal(members, "principal")),
                Objects.requireNonNull(decimal(members, "rate")),
                date(members, "dueDate"),
                decimal(members, "published"),
                movedEntries(members.get("moved")));
      }
      return new ScheduleRepair(
          integer(stored, "frequency"), adjustments, mismatch, repayment, perBond);
    } catch (NullPointerException | DateTimeException e) {
      throw new IllegalArgumentException("Unreadable schedule repair", e);
    }
  }

  private static List<Moved> movedEntries(@Nullable Object value) {
    if (!(value instanceof List<?> entries)) {
      throw new IllegalArgumentException("Not a list: moved");
    }
    return entries.stream()
        .map(ScheduleRepair::object)
        .map(
            members ->
                new Moved(
                    requiredDate(members, "dueDate"),
                    PaymentKind.valueOf(requiredText(members, "kind"))))
        .toList();
  }

  private static Map<String, Object> stored(PerBond perBond) {
    Map<String, Object> members = new LinkedHashMap<>();
    members.put("code", perBond.code().name());
    members.put("units", plain(perBond.units()));
    members.put("principal", plain(perBond.principal()));
    members.put("rate", plain(perBond.rate()));
    members.put("dueDate", Objects.toString(perBond.dueDate(), null));
    members.put("published", plain(perBond.published()));
    members.put(
        "moved",
        perBond.moved().stream()
            .map(
                entry -> Map.of("dueDate", entry.dueDate().toString(), "kind", entry.kind().name()))
            .toList());
    return members;
  }

  private static Map<String, Object> stored(Repayment repayment) {
    Map<String, Object> members = new LinkedHashMap<>();
    members.put("dueDate", repayment.dueDate().toString());
    members.put("code", repayment.code().name());
    members.put("principal", plain(repayment.principal()));
    members.put("published", plain(repayment.published()));
    members.put("rate", plain(repayment.rate()));
    return members;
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
