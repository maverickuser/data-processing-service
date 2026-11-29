package com.bondplatform.dataprocessing.shared.adapter.database;

import java.util.List;
import java.util.Set;
import java.util.stream.Stream;
import org.flywaydb.core.api.CoreErrorCode;
import org.flywaydb.core.api.ErrorCode;
import org.flywaydb.core.api.output.RepairOutput;
import org.flywaydb.core.api.output.RepairResult;
import org.flywaydb.core.api.output.ValidateOutput;
import org.flywaydb.core.api.output.ValidateResult;

/**
 * Limits the migration function's repair mode to failed V12 to V14 entries of the schema history
 * (LLD section 22.1). Flyway {@code repair} also realigns the checksums of applied migrations and
 * marks missing ones deleted, which would hide an edited applied migration; applied migrations are
 * frozen, so repair refuses to run when the history needs anything else.
 */
public final class RepairableHistory {

  /** The versions of migrations V12, V13 and V14. */
  static final Set<String> SCREENER_VERSIONS = Set.of("12", "13", "14");

  private RepairableHistory() {}

  /**
   * Passes when Flyway's validation found nothing but failed V12 to V14 entries and pending
   * migrations, which repair leaves alone.
   *
   * @throws IllegalStateException naming each other finding, before repair changes anything
   */
  public static void requireOnlyFailedScreenerMigrations(ValidateResult validation) {
    List<String> refused =
        validation.invalidMigrations.stream()
            .filter(finding -> !repairable(finding))
            .map(finding -> finding.version + " " + code(finding))
            .toList();
    if (!refused.isEmpty()) {
      throw new IllegalStateException(
          "Repair refused: the schema history needs more than removing failed V12 to V14"
              + " entries: "
              + String.join(", ", refused));
    }
  }

  /**
   * Passes when repair removed only V12 to V14 entries and aligned or deleted none.
   *
   * @throws IllegalStateException otherwise, so the deployment stops
   */
  public static void requireOnlyScreenerChanges(RepairResult repaired) {
    boolean onlyScreener =
        repaired.migrationsRemoved.stream()
            .allMatch(entry -> SCREENER_VERSIONS.contains(entry.version));
    if (!onlyScreener
        || !repaired.migrationsAligned.isEmpty()
        || !repaired.migrationsDeleted.isEmpty()) {
      throw new IllegalStateException(
          "Repair changed more than failed V12 to V14 entries: removed "
              + versions(repaired.migrationsRemoved)
              + ", aligned "
              + versions(repaired.migrationsAligned)
              + ", deleted "
              + versions(repaired.migrationsDeleted));
    }
  }

  /** Returns the versions of the entries, comma-separated, or {@code none}. */
  public static String versions(List<RepairOutput> entries) {
    return entries.isEmpty()
        ? "none"
        : String.join(",", entries.stream().map(entry -> entry.version).toList());
  }

  private static boolean repairable(ValidateOutput finding) {
    ErrorCode code = finding.errorDetails == null ? null : finding.errorDetails.errorCode;
    return code == CoreErrorCode.RESOLVED_VERSIONED_MIGRATION_NOT_APPLIED
        || (code == CoreErrorCode.FAILED_VERSIONED_MIGRATION
            && SCREENER_VERSIONS.contains(finding.version));
  }

  private static String code(ValidateOutput finding) {
    return Stream.ofNullable(finding.errorDetails)
        .map(details -> String.valueOf(details.errorCode))
        .findFirst()
        .orElse("UNKNOWN");
  }
}
