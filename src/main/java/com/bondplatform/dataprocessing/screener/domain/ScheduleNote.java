package com.bondplatform.dataprocessing.screener.domain;

import java.time.LocalDate;
import java.util.stream.Collectors;

/**
 * The note a bond shows about its payment schedule (LLD section 28.4): the server words it, so the
 * site only renders.
 *
 * @param status whether the schedule was repaired or refused
 * @param title the note's title
 * @param text what was done, amounts per one bond
 */
public record ScheduleNote(Status status, String title, String text) {

  /** The two outcomes of the schedule check that a bond shows. */
  public enum Status {
    REPAIRED,
    MISMATCH
  }

  /**
   * Words a stored repair.
   *
   * @param repair the stored repair
   * @param asOfDate the date before which a coupon counts as past
   * @return the note
   */
  public static ScheduleNote of(ScheduleRepair repair, LocalDate asOfDate) {
    ScheduleRepair.Mismatch mismatch = repair.mismatch();
    if (mismatch != null) {
      return new ScheduleNote(
          Status.MISMATCH,
          "Schedule differs from the bond's terms",
          ScheduleTexts.of(mismatch, repair.frequency()));
    }
    ScheduleRepair.Repayment repayment = repair.repayment();
    if (repayment != null) {
      return new ScheduleNote(Status.REPAIRED, "Repayment worked out", ScheduleTexts.of(repayment));
    }
    ScheduleRepair.PerBond perBond = repair.perBond();
    String adjusted =
        repair.adjustments().stream()
            .map(adjustment -> ScheduleTexts.of(adjustment, repair.frequency(), asOfDate))
            .collect(Collectors.joining(" "));
    if (perBond == null) {
      return new ScheduleNote(Status.REPAIRED, "Schedule repaired", adjusted);
    }
    if (!adjusted.isEmpty()) {
      return new ScheduleNote(
          Status.REPAIRED, "Schedule repaired", ScheduleTexts.of(perBond) + " " + adjusted);
    }
    return new ScheduleNote(
        Status.REPAIRED,
        perBond.code() == ScheduleRepair.PerBondCode.REDEMPTION_PER_BOND
            ? "Repayment corrected"
            : "Shown for one bond",
        ScheduleTexts.of(perBond));
  }
}
