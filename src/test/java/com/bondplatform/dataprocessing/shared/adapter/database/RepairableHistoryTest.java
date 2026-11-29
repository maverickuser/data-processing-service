package com.bondplatform.dataprocessing.shared.adapter.database;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import org.flywaydb.core.api.CoreErrorCode;
import org.flywaydb.core.api.ErrorDetails;
import org.flywaydb.core.api.output.RepairOutput;
import org.flywaydb.core.api.output.RepairResult;
import org.flywaydb.core.api.output.ValidateOutput;
import org.flywaydb.core.api.output.ValidateResult;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

// Review R2: repair removes failed V12 to V14 entries and changes nothing else in the history
class RepairableHistoryTest {

  @Test
  void failedScreenerEntriesAndPendingMigrationsMayBeRepaired() {
    assertThatCode(
            () ->
                RepairableHistory.requireOnlyFailedScreenerMigrations(
                    validation(
                        finding("12", CoreErrorCode.FAILED_VERSIONED_MIGRATION),
                        finding("13", CoreErrorCode.RESOLVED_VERSIONED_MIGRATION_NOT_APPLIED),
                        finding("14", CoreErrorCode.RESOLVED_VERSIONED_MIGRATION_NOT_APPLIED))))
        .doesNotThrowAnyException();
  }

  @ParameterizedTest
  @CsvSource({
    "5, FAILED_VERSIONED_MIGRATION",
    "10, CHECKSUM_MISMATCH",
    "12, CHECKSUM_MISMATCH",
    "9, APPLIED_VERSIONED_MIGRATION_NOT_RESOLVED",
    "11, DESCRIPTION_MISMATCH",
    "11, TYPE_MISMATCH"
  })
  void anyOtherFindingIsRefused(String version, CoreErrorCode code) {
    assertThatThrownBy(
            () ->
                RepairableHistory.requireOnlyFailedScreenerMigrations(
                    validation(
                        finding("12", CoreErrorCode.FAILED_VERSIONED_MIGRATION),
                        finding(version, code))))
        .isInstanceOf(IllegalStateException.class)
        .hasMessageEndingWith(": " + version + " " + code);
  }

  @Test
  void findingWithoutDetailsIsRefused() {
    assertThatThrownBy(
            () ->
                RepairableHistory.requireOnlyFailedScreenerMigrations(
                    validation(new ValidateOutput("12", "x", "V12.sql", null))))
        .hasMessageEndingWith(": 12 UNKNOWN");
  }

  @Test
  void repairThatRemovedOnlyScreenerEntriesPasses() {
    RepairResult repaired = repair();
    repaired.migrationsRemoved = List.of(entry("12"), entry("14"));

    assertThatCode(() -> RepairableHistory.requireOnlyScreenerChanges(repaired))
        .doesNotThrowAnyException();
    assertThat(RepairableHistory.versions(repaired.migrationsRemoved)).isEqualTo("12,14");
    assertThat(RepairableHistory.versions(List.of())).isEqualTo("none");
  }

  @Test
  void repairThatChangedAnythingElseFails() {
    RepairResult removedOther = repair();
    removedOther.migrationsRemoved = List.of(entry("12"), entry("5"));
    RepairResult aligned = repair();
    aligned.migrationsAligned = List.of(entry("10"));
    RepairResult deleted = repair();
    deleted.migrationsDeleted = List.of(entry("9"));

    assertThatThrownBy(() -> RepairableHistory.requireOnlyScreenerChanges(removedOther))
        .hasMessageContaining("removed 12,5");
    assertThatThrownBy(() -> RepairableHistory.requireOnlyScreenerChanges(aligned))
        .hasMessageContaining("aligned 10");
    assertThatThrownBy(() -> RepairableHistory.requireOnlyScreenerChanges(deleted))
        .hasMessageContaining("deleted 9");
  }

  private static RepairResult repair() {
    return new RepairResult("12.4.0", "data_processing");
  }

  private static RepairOutput entry(String version) {
    return new RepairOutput(version, "migration", "V" + version + ".sql");
  }

  private static ValidateResult validation(ValidateOutput... findings) {
    return new ValidateResult(
        "12.4.0", "data_processing", null, false, 14, List.of(findings), List.of());
  }

  private static ValidateOutput finding(String version, CoreErrorCode code) {
    return new ValidateOutput(
        version, "migration", "V" + version + ".sql", new ErrorDetails(code, ""));
  }
}
