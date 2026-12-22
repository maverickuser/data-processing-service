package com.bondplatform.dataprocessing.admission.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

import com.bondplatform.dataprocessing.shared.domain.JobId;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** U-ADM-06: the label's form and the identities it gives a readmitted job (LLD 25.3). */
class ReprocessLabelTest {

  private static final JobId ORIGINAL =
      new JobId(UUID.fromString("0b6f0a52-6b1e-4d0c-9f43-2f3a5d1c7e10"));

  @Test
  void namesTheReadmittedJob() {
    ReprocessLabel label = new ReprocessLabel("bond-page-data-1");

    assertThat(label.idempotencyKeyFor(ORIGINAL))
        .isEqualTo("reprocess:bond-page-data-1:0b6f0a52-6b1e-4d0c-9f43-2f3a5d1c7e10");
    // The catch-up finds the label's jobs by this prefix; the closing colon keeps label l1 from
    // matching l10.
    assertThat(label.keyPrefix()).isEqualTo("reprocess:bond-page-data-1:");
    assertThat(label.eventIdFor(ORIGINAL))
        .isEqualTo(
            "urn:bond-platform:reprocess:bond-page-data-1:0b6f0a52-6b1e-4d0c-9f43-2f3a5d1c7e10");
  }

  @ParameterizedTest
  @ValueSource(strings = {"a", "0", "-", "abcdefghij-0123456789-abcdefghij-0123456"})
  void acceptsOneToFortyCharactersOfItsAlphabet(String value) {
    assertThat(new ReprocessLabel(value).value()).isEqualTo(value);
  }

  @ParameterizedTest
  @ValueSource(
      strings = {
        "",
        "abcdefghij-0123456789-abcdefghij-01234567",
        "Upper",
        "a:b",
        "a/b",
        "a b",
        "a_b",
        "a\nb",
        "é"
      })
  void rejectsAnythingElseWithoutRepeatingIt(String value) {
    assertThatIllegalArgumentException()
        .isThrownBy(() -> new ReprocessLabel(value))
        .withMessage("A label is 1 to 40 characters of a-z, 0-9 and -");
  }
}
