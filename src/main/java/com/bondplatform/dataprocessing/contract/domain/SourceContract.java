package com.bondplatform.dataprocessing.contract.domain;

import java.util.List;
import org.jspecify.annotations.Nullable;

/**
 * A stage-1 contract: how to read one dataset's source files into validated canonical records.
 *
 * <p>The contract is data. It names fields, types, and rules from the fixed {@link RuleRegistry};
 * it cannot supply code.
 */
public sealed interface SourceContract {

  /** Returns this contract's identity. */
  ContractId id();

  /** Returns the dataset whose submissions select this contract. */
  DatasetUrn dataset();

  /**
   * The contract for a CSV dataset.
   *
   * @param maxBytes the largest accepted file size
   * @param fields the selected columns, in contract order
   * @param rowRules comparisons between two fields of the same row
   * @param duplicateKey the canonical field whose repeats are resolved within a file
   * @param footer the rule for records after the last data record, or {@code null} for none
   */
  record Csv(
      ContractId id,
      DatasetUrn dataset,
      long maxBytes,
      List<CsvField> fields,
      List<RowRule> rowRules,
      String duplicateKey,
      @Nullable FooterRule footer)
      implements SourceContract {

    /** Copies the lists so the contract is immutable. */
    public Csv {
      fields = List.copyOf(fields);
      rowRules = List.copyOf(rowRules);
    }

    /** Creates a contract that has no footer rule. */
    public Csv(
        ContractId id,
        DatasetUrn dataset,
        long maxBytes,
        List<CsvField> fields,
        List<RowRule> rowRules,
        String duplicateKey) {
      this(id, dataset, maxBytes, fields, rowRules, duplicateKey, null);
    }
  }

  /** The footer rules a CSV contract can name with {@code file.footer} (LLD section 5.1). */
  enum FooterRule {
    /** Trailing one-cell records whose text starts with {@code NOTE:-} are skipped and counted. */
    BSE_NOTE("bseNote");

    private final String contractName;

    FooterRule(String contractName) {
      this.contractName = contractName;
    }

    /**
     * Returns the rule a contract names.
     *
     * @throws IllegalArgumentException if no rule has that name
     */
    public static FooterRule fromContractName(String name) {
      for (FooterRule rule : values()) {
        if (rule.contractName.equals(name)) {
          return rule;
        }
      }
      throw new IllegalArgumentException("Unknown footer rule: " + name);
    }
  }

  /**
   * The contract for a JSON dataset made of several files about one security.
   *
   * @param maxCombinedBytes the largest accepted total size of the listed files
   * @param scalars single-valued fields
   * @param collections repeated entries, each with its own fields
   */
  record Json(
      ContractId id,
      DatasetUrn dataset,
      long maxCombinedBytes,
      List<JsonField> scalars,
      List<JsonCollection> collections)
      implements SourceContract {

    /** Copies the lists so the contract is immutable. */
    public Json {
      scalars = List.copyOf(scalars);
      collections = List.copyOf(collections);
    }
  }

  /**
   * One selected CSV column.
   *
   * @param name the canonical field name
   * @param header the source column header
   * @param requiredValue whether every row must hold a non-blank value
   * @param normalize names of normalizers, applied in order
   * @param validate names of validators applied to the parsed value
   * @param ignoreInvalid whether an invalid value drops only this field's value, recording its
   *     error, instead of quarantining the row
   */
  record CsvField(
      String name,
      String header,
      FieldType type,
      boolean requiredValue,
      List<String> normalize,
      List<String> validate,
      boolean ignoreInvalid) {

    /** Copies the lists so the field is immutable. */
    public CsvField {
      normalize = List.copyOf(normalize);
      validate = List.copyOf(validate);
    }
  }

  /**
   * A comparison that must hold between two fields of a row when both are present and valid.
   *
   * @param left the canonical name of the left operand
   * @param right the canonical name of the right operand
   */
  record RowRule(Comparison comparison, String left, String right) {}

  /** The comparisons a row rule can name. */
  enum Comparison {
    GREATER_THAN_OR_EQUAL("greaterThanOrEqual"),
    LESS_THAN_OR_EQUAL("lessThanOrEqual");

    private final String contractName;

    Comparison(String contractName) {
      this.contractName = contractName;
    }

    /**
     * Returns the comparison a contract names.
     *
     * @throws IllegalArgumentException if no comparison has that name
     */
    public static Comparison fromContractName(String name) {
      for (Comparison comparison : values()) {
        if (comparison.contractName.equals(name)) {
          return comparison;
        }
      }
      throw new IllegalArgumentException("Unknown row rule: " + name);
    }
  }

  /**
   * One selected JSON value.
   *
   * @param name the canonical field name
   * @param path where the value is: a full path for a scalar, a property name inside a collection
   * @param withholdRawValue whether an error of this field is stored and served without its raw
   *     value, because the value may name a person (contract key {@code withholdRawValue}, LLD
   *     section 16); the canonical evidence keeps it either way
   */
  record JsonField(String name, String path, FieldType type, boolean withholdRawValue) {}

  /**
   * A repeated JSON structure.
   *
   * @param name the canonical collection name
   * @param path the path selecting every entry, ending in {@code [*]}
   * @param fields the fields read from each entry
   */
  record JsonCollection(String name, String path, List<JsonField> fields) {

    /** Copies the list so the collection is immutable. */
    public JsonCollection {
      fields = List.copyOf(fields);
    }
  }
}
