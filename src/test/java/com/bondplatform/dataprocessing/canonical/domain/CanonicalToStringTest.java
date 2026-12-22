package com.bondplatform.dataprocessing.canonical.domain;

import static org.assertj.core.api.Assertions.assertThat;

import com.bondplatform.dataprocessing.contract.domain.SourceValue;
import java.util.List;
import org.junit.jupiter.api.Test;

/** The text form of canonical values holds no source value, which may name a person (LLD 16). */
class CanonicalToStringTest {

  @Test
  void textFormsOmitTheGuarantorName() {
    JsonCollectionEntry entry =
        NsdlContract.sampleEntries("INE999Z07012_instrument-details.json").stream()
            .filter(e -> e.collection().equals("guarantees"))
            .toList()
            .get(1);
    JsonCanonicalField field = entry.fields().getFirst();

    assertThat(new SourceValue.Text("Test Person One").toString()).doesNotContain("Test Person");
    assertThat(field.toString()).doesNotContain("Test Person").contains("guaranteed_by");
    assertThat(entry.toString())
        .doesNotContain("Test Person")
        .contains("guarantees")
        .contains("ACCEPTED");
    assertThat(List.of(entry).toString()).doesNotContain("Test Person");
  }
}
