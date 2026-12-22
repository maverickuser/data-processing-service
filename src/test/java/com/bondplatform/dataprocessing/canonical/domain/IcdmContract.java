package com.bondplatform.dataprocessing.canonical.domain;

import com.bondplatform.dataprocessing.contract.adapter.config.ClasspathContractCatalog;
import com.bondplatform.dataprocessing.contract.adapter.config.ContractProperties.ContractPair;
import com.bondplatform.dataprocessing.contract.adapter.yaml.YamlContractLoader;
import com.bondplatform.dataprocessing.contract.application.PinnedContracts;
import com.bondplatform.dataprocessing.contract.domain.ContractValidator;
import com.bondplatform.dataprocessing.contract.domain.DatasetUrn;
import com.bondplatform.dataprocessing.contract.domain.RuleRegistry;
import com.bondplatform.dataprocessing.contract.domain.SourceContract;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.util.List;

/** The real reported-trades (icdm) contracts and the real fixture, loaded for tests. */
public final class IcdmContract {

  /** The dataset of BSE's reported trades. */
  public static final DatasetUrn DATASET =
      new DatasetUrn("urn:bond-platform:dataset:bse-icdm-trades");

  /** The real icdm contracts, source and mapping. */
  public static final PinnedContracts PINNED =
      new ClasspathContractCatalog(
              new YamlContractLoader(), new ContractValidator(RuleRegistry.standard()))
          .load(List.of(new ContractPair("bse-icdm-csv-v1", "bse-icdm-mapping-v1")))
          .contractsFor(DATASET);

  /** The source contract, as its CSV form. */
  public static final SourceContract.Csv CONTRACT = (SourceContract.Csv) PINNED.source();

  /** The real header of BSE's icdm file. */
  static final String HEADER =
      "Security Code,Issuer Name,Coupon (%),Maturity Date,LTP,Weighted Average Price,"
          + "Weighted Average Yield,Turnover (Rs. Lakh),ISIN No.,Face Value";

  private IcdmContract() {}

  /** Returns the bytes of the real icdm fixture (the real header, rows and tail). */
  public static byte[] fixture() {
    try (InputStream stream =
        IcdmContract.class.getResourceAsStream("/fixtures/bse/BSE_icdm01102026.csv")) {
      return stream.readAllBytes();
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }
}
