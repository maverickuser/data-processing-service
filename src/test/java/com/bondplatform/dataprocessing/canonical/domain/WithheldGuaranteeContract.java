package com.bondplatform.dataprocessing.canonical.domain;

import com.bondplatform.dataprocessing.contract.adapter.yaml.YamlContractLoader;
import com.bondplatform.dataprocessing.contract.domain.ContractValidator;
import com.bondplatform.dataprocessing.contract.domain.RuleRegistry;
import com.bondplatform.dataprocessing.contract.domain.SourceContract;
import com.bondplatform.dataprocessing.shared.domain.Isin;
import java.util.List;

/**
 * A JSON source contract for tests that withholds the raw values of the three guarantee text fields
 * as {@code nsdl-security-json-v5} will (decision 0022, LLD sections 15.8 and 16), read by the real
 * loader. No shipped contract sets {@code withholdRawValue} yet.
 */
public final class WithheldGuaranteeContract {

  /** The contract text; {@code guarantee_percent} keeps its raw value. */
  public static final String YAML =
      """
      id: guarantee-test-json
      version: v1
      dataset: urn:bond-platform:dataset:guarantee-test
      format: json
      file:
        maxCombinedBytes: 1048576
      scalars:
        issuer_name: { path: $.issuerName, type: text }
      collections:
        guarantees:
          path: $.instrumentsVo.instruments.creditEnhancement.guaranteeDetails[*]
          fields:
            guaranteed_by:     { path: guaranteedBy, type: text, withholdRawValue: true }
            guarantee_nature:  { path: guaranteeNature, type: text, withholdRawValue: true }
            other_details:     { path: otherDetails, type: text, withholdRawValue: true }
            guarantee_percent: { path: guaranteePercent, type: decimal, withholdRawValue: false }
      """;

  /** The contract, loaded and checked as the service checks its contracts. */
  public static final SourceContract.Json CONTRACT = load();

  /**
   * One guarantee entry whose three text fields have values of the wrong kind, each naming a
   * person, and whose percent is not a number.
   */
  public static final String INVALID_ENTRY =
      """
      {"instrumentsVo": {"instruments": {"creditEnhancement": {"guaranteeDetails": [
        {"guaranteedBy": {"name": "Ramesh Kumar Sharma"},
         "guaranteeNature": 4242,
         "otherDetails": ["Ramesh Kumar Sharma", "Personal"],
         "guaranteePercent": "abc"}]}}}}
      """;

  private WithheldGuaranteeContract() {}

  /** Returns stage 1's result for a file of {@code INE831R08076} holding the JSON text. */
  public static JsonFileCanonical.Read canonical(String json) {
    return (JsonFileCanonical.Read)
        new JsonCanonicalizer(CONTRACT, RuleRegistry.standard())
            .canonicalize(Isin.of("INE831R08076"), new JsonRead.Parsed(NsdlContract.parse(json)));
  }

  /** Returns the evidence of an instrument-details file holding the JSON text. */
  public static JsonFileEvidence evidence(String json) {
    return new JsonFileEvidence(
        "data-fetch-service-artifacts",
        "nsdl/INE831R08076/run_201/INE831R08076_instrument-details.json",
        canonical(json),
        List.of());
  }

  private static SourceContract.Json load() {
    SourceContract source = new YamlContractLoader().loadSourceContract(YAML);
    List<String> problems = new ContractValidator(RuleRegistry.standard()).problemsIn(source);
    if (!problems.isEmpty()) {
      throw new IllegalStateException("Invalid test contract: " + problems);
    }
    return (SourceContract.Json) source;
  }
}
