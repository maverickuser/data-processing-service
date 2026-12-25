#!/usr/bin/env ruby
# Verify the processing contracts and OpenAPI documents are present and well formed:
# - exactly the expected contracts exist (the shipped BSE v2 and NSDL v4 files and NSDL v5 files stay
#   beside the running v3 and v6, decisions 0022, 0023 and 0038), parse, and carry their identifying keys;
# - each mapping contract names an existing source contract;
# - each OpenAPI document has the same content in its YAML and JSON forms and the core sections;
# - every schema in an OpenAPI document uses only JSON Schema 2020-12 and OpenAPI 3.1 keywords (or
#   x- extensions), with well-formed subschema lists and maps;
# - no OpenAPI document holds a null value, except as a literal instance (a schema's const, default
#   or example, or an item of its enum or examples, which must be lists), inside an example payload
#   (an `example`, or the `value` of an Example Object), or under an x- extension. A plain YAML
#   scalar with a comma inside a flow mapping, such as `{ description: a, b }`, parses as a stray key
#   `b` with a null value, so this catches a description cut short (D17b).
require 'json'
require 'yaml'

ROOT = ARGV[0] || '.'

SOURCE_CONTRACTS = %w[bse-debt-bhavcopy-csv-v2 bse-debt-bhavcopy-csv-v3 nsdl-security-json-v4 nsdl-security-json-v5 nsdl-security-json-v6].freeze
MAPPING_CONTRACTS = %w[bse-debt-bhavcopy-mapping-v2 bse-debt-bhavcopy-mapping-v3 nsdl-security-mapping-v4 nsdl-security-mapping-v5 nsdl-security-mapping-v6].freeze
OPENAPI_DOCUMENTS = %w[data-processing-service-openapi data-processing-service-read-openapi].freeze
# The reported-trades dataset (decision 0027): its contracts are added to the lists above.
REPORTED_TRADES_SOURCE_CONTRACTS = %w[bse-icdm-csv-v1].freeze
REPORTED_TRADES_MAPPING_CONTRACTS = %w[bse-icdm-mapping-v1].freeze
ALL_SOURCE_CONTRACTS = (SOURCE_CONTRACTS + REPORTED_TRADES_SOURCE_CONTRACTS).freeze
ALL_MAPPING_CONTRACTS = (MAPPING_CONTRACTS + REPORTED_TRADES_MAPPING_CONTRACTS).freeze

# JSON Schema 2020-12 keywords (core, applicator, unevaluated, validation, format, content and
# meta-data vocabularies) plus the fixed fields OpenAPI 3.1 adds to its Schema Object.
SCHEMA_KEYWORDS = %w[
  $schema $id $ref $anchor $dynamicRef $dynamicAnchor $vocabulary $comment $defs
  allOf anyOf oneOf not if then else dependentSchemas prefixItems items contains
  properties patternProperties additionalProperties propertyNames
  unevaluatedItems unevaluatedProperties
  type enum const multipleOf maximum exclusiveMaximum minimum exclusiveMinimum
  maxLength minLength pattern maxItems minItems uniqueItems maxContains minContains
  maxProperties minProperties required dependentRequired
  format contentEncoding contentMediaType contentSchema
  title description default deprecated readOnly writeOnly examples
  discriminator xml externalDocs example
].freeze
# Keywords whose value is a literal instance, where null is a meaningful value.
LITERAL_KEYWORDS = %w[const default example].freeze
# Keywords whose value is a list of literal instances; null is meaningful only as an item.
LITERAL_LIST_KEYWORDS = %w[enum examples].freeze
# Keywords holding one subschema, a list of subschemas, or a map from names to subschemas.
SUBSCHEMA_KEYWORDS = %w[
  not if then else items contains additionalProperties propertyNames
  unevaluatedItems unevaluatedProperties contentSchema
].freeze
SUBSCHEMA_LIST_KEYWORDS = %w[allOf anyOf oneOf prefixItems].freeze
SUBSCHEMA_MAP_KEYWORDS = %w[$defs properties patternProperties dependentSchemas].freeze

def load_yaml(path)
  YAML.safe_load(File.read(path), aliases: true)
end

def contract_failures(root)
  failures = []
  expected = (ALL_SOURCE_CONTRACTS + ALL_MAPPING_CONTRACTS).sort
  found = Dir[File.join(root, 'contracts', '*.yaml')].map { |path| File.basename(path, '.yaml') }.sort
  failures << "contracts/: expected #{expected.join(', ')} but found #{found.join(', ')}" unless found == expected

  (found & expected).each do |name|
    path = File.join(root, 'contracts', "#{name}.yaml")
    contract = load_yaml(path)
    unless contract.is_a?(Hash)
      failures << "#{path}: not a mapping"
      next
    end
    required = ALL_SOURCE_CONTRACTS.include?(name) ? %w[id version dataset format] : %w[id version sourceContract]
    missing = required.reject { |key| contract[key] }
    failures << "#{path}: missing #{missing.join(', ')}" unless missing.empty?
    failures << "#{path}: id and version do not match the file name" unless "#{contract['id']}-#{contract['version']}" == name
    source = contract['sourceContract']
    failures << "#{path}: unknown sourceContract #{source}" if source && !ALL_SOURCE_CONTRACTS.include?(source)
  rescue Psych::Exception => e
    failures << "#{path}: #{e.message}"
  end
  failures
end

# Returns `where/...: null value` for every null inside a value, skipping x- extensions.
def null_failures(value, where)
  case value
  when nil
    ["#{where}: null value"]
  when Hash
    value.flat_map { |key, item| key.to_s.start_with?('x-') ? [] : null_failures(item, "#{where}/#{key}") }
  when Array
    value.each_with_index.flat_map { |item, index| null_failures(item, "#{where}/#{index}") }
  else
    []
  end
end

# Returns the failures of one schema and its subschemas; `where` names the schema's location.
def schema_failures(schema, where)
  return [] if schema == true || schema == false
  return ["#{where}: schema is not an object"] unless schema.is_a?(Hash)

  failures = []
  schema.each do |keyword, value|
    keyword = keyword.to_s
    next if keyword.start_with?('x-')

    unless SCHEMA_KEYWORDS.include?(keyword)
      failures << "#{where}: unknown schema keyword #{keyword.inspect}"
      next
    end
    path = "#{where}/#{keyword}"
    if LITERAL_KEYWORDS.include?(keyword)
      next
    elsif LITERAL_LIST_KEYWORDS.include?(keyword)
      failures << "#{path}: not a list" unless value.is_a?(Array)
    elsif value.nil?
      failures << "#{where}: #{keyword} is null"
    elsif SUBSCHEMA_KEYWORDS.include?(keyword)
      failures.concat(schema_failures(value, path))
    elsif SUBSCHEMA_LIST_KEYWORDS.include?(keyword)
      next failures << "#{path}: not a list" unless value.is_a?(Array)

      value.each_with_index { |item, index| failures.concat(schema_failures(item, "#{path}/#{index}")) }
    elsif SUBSCHEMA_MAP_KEYWORDS.include?(keyword)
      next failures << "#{path}: not a mapping" unless value.is_a?(Hash)

      value.each { |name, item| failures.concat(schema_failures(item, "#{path}/#{name}")) }
    else
      failures.concat(null_failures(value, path))
    end
  end
  failures
end

# Returns the failures of a map from names to Example Objects (or Reference Objects): each is checked
# like the rest of the document, except its `value`, which is an example payload.
def example_map_failures(examples, where)
  return ["#{where}: not a mapping"] unless examples.is_a?(Hash)

  examples.flat_map do |name, example|
    path = "#{where}/#{name}"
    next document_failures(example, path) unless example.is_a?(Hash)

    example.flat_map { |key, value| key.to_s == 'value' ? [] : document_failures({ key => value }, path) }
  end
end

# Returns the failures of an OpenAPI document outside and inside its schemas: a null value anywhere,
# and the schema failures of the named component schemas and of each `schema` of a parameter,
# header or media type, wherever it appears. An `example` payload, the `value` of an Example
# Object, and x- extensions are not inspected.
def document_failures(node, where)
  case node
  when nil
    ["#{where}: null value"]
  when Hash
    node.flat_map do |key, value|
      key = key.to_s
      path = "#{where}/#{key}"
      if key == 'example' || key.start_with?('x-')
        []
      elsif key == 'examples'
        example_map_failures(value, path)
      elsif key == 'schema'
        schema_failures(value, path)
      elsif key == 'schemas' && where.end_with?('/components')
        value.is_a?(Hash) ? value.flat_map { |name, item| schema_failures(item, "#{path}/#{name}") } : ["#{path}: not a mapping"]
      else
        document_failures(value, path)
      end
    end
  when Array
    node.each_with_index.flat_map { |item, index| document_failures(item, "#{where}/#{index}") }
  else
    []
  end
end

def openapi_failures(root)
  OPENAPI_DOCUMENTS.flat_map do |name|
    yaml_path = File.join(root, 'docs', 'specs', "#{name}.yaml")
    json_path = File.join(root, 'docs', 'specs', "#{name}.json")
    from_yaml = load_yaml(yaml_path)
    from_json = JSON.parse(File.read(json_path))
    failures = []
    failures << "#{name}: YAML and JSON forms differ" unless from_yaml == from_json
    missing = %w[openapi info paths components].reject { |key| from_yaml.is_a?(Hash) && from_yaml[key] }
    failures << "#{name}: missing #{missing.join(', ')}" unless missing.empty?
    failures << "#{name}: no paths defined" if from_yaml.is_a?(Hash) && from_yaml['paths'].is_a?(Hash) && from_yaml['paths'].empty?
    failures.concat(document_failures(from_yaml, name)) if from_yaml.is_a?(Hash)
    failures
  rescue Psych::Exception, JSON::ParserError, SystemCallError => e
    ["#{name}: #{e.message}"]
  end
end

failures = contract_failures(ROOT) + openapi_failures(ROOT)
if failures.empty?
  puts "Contracts valid: #{ALL_SOURCE_CONTRACTS.size + ALL_MAPPING_CONTRACTS.size} processing contracts, #{OPENAPI_DOCUMENTS.size} OpenAPI documents."
else
  warn failures.join("\n")
  exit 1
end
