package com.bondplatform.dataprocessing.admission.domain;

import static org.assertj.core.api.Assertions.assertThat;

import com.bondplatform.dataprocessing.contract.domain.DatasetUrn;
import org.junit.jupiter.api.Test;

/** U-ADM-05: each input value selects exactly one dataset (LLD 25.2). */
class ReprocessDatasetTest {

  @Test
  void selectsTheBhavcopyAndTheNsdlDatasets() {
    assertThat(ReprocessDataset.BSE.urn())
        .isEqualTo(new DatasetUrn("urn:bond-platform:dataset:bse-debt-trades"));
    assertThat(ReprocessDataset.NSDL.urn())
        .isEqualTo(new DatasetUrn("urn:bond-platform:dataset:nsdl-security"));
    assertThat(ReprocessDataset.values()).hasSize(2);
  }
}
