#!/usr/bin/env bash
# Invoke the new migration version synchronously, then move live aliases to published versions.
# With REPAIR_SCREENER_INDEXES=true (the deploy workflow's manual input repair_screener_indexes),
# first invoke the migration function's repair mode, which drops invalid V12-V14 indexes and runs
# Flyway repair; the normal migration that follows rebuilds them (LLD section 22.1).
set -euo pipefail

repair="${REPAIR_SCREENER_INDEXES:-false}"
if [ "$repair" != true ] && [ "$repair" != false ]; then
  echo "::error::REPAIR_SCREENER_INDEXES must be true or false."
  exit 1
fi

outputs_file="${1:?Pass terraform output -json from infra/application}"
invocation_file="$(mktemp)"
response_file="$(mktemp)"
alias_file="$(mktemp)"
trap 'rm -f "$invocation_file" "$response_file" "$alias_file"' EXIT

jq -e '
  .function_names.value as $names |
  .published_versions.value as $versions |
  .alias_name.value == "live" and
  ($names | type == "object" and has("migration")) and
  ($versions | type == "object" and (keys == ($names | keys))) and
  all($versions[]; type == "string" and test("^[0-9]+$"))
' "$outputs_file" >/dev/null

# A version in the VPC stays Pending until its network interfaces exist, and invoking it then
# fails. Wait for every published version, so neither the migration nor any alias meets one.
jq -r '.function_names.value | keys[]' "$outputs_file" | while IFS= read -r name; do
  function_name="$(jq -er --arg name "$name" '.function_names.value[$name]' "$outputs_file")"
  version="$(jq -er --arg name "$name" '.published_versions.value[$name]' "$outputs_file")"
  aws lambda wait published-version-active --function-name "$function_name" --qualifier "$version"
done

migration_name="$(jq -er '.function_names.value.migration' "$outputs_file")"
migration_version="$(jq -er '.published_versions.value.migration' "$outputs_file")"
# The CLI's default 60 s read timeout is shorter than the migration function's 300 s timeout,
# and a CLI retry would start a second Flyway run. Wait well past the function timeout, which
# excludes SnapStart restore and network time; never retry.
invoke_migration() {
  AWS_MAX_ATTEMPTS=1 aws lambda invoke \
    --cli-connect-timeout 10 \
    --cli-read-timeout 360 \
    --function-name "$migration_name" \
    --qualifier "$migration_version" \
    --invocation-type RequestResponse \
    --cli-binary-format raw-in-base64-out \
    --payload "$1" \
    "$response_file" >"$invocation_file"
  jq -e '.StatusCode == 200 and (has("FunctionError") | not)' "$invocation_file" >/dev/null
}

if [ "$repair" = true ]; then
  invoke_migration '{"repair": true}'
  jq -e 'type == "string" and startswith("repaired ")' "$response_file" >/dev/null
  echo "Migration version $migration_version $(jq -r . "$response_file")."
fi

invoke_migration '{}'
jq -e 'type == "string" and startswith("applied migrations=")' "$response_file" >/dev/null
echo "Migration version $migration_version succeeded."

jq -r '.function_names.value | keys[]' "$outputs_file" | while IFS= read -r name; do
  function_name="$(jq -er --arg name "$name" '.function_names.value[$name]' "$outputs_file")"
  version="$(jq -er --arg name "$name" '.published_versions.value[$name]' "$outputs_file")"
  aws lambda get-alias --function-name "$function_name" --name live >"$alias_file"
  jq -e '(.RoutingConfig.AdditionalVersionWeights // {}) | length == 0' "$alias_file" >/dev/null
  current="$(jq -er '.FunctionVersion' "$alias_file")"
  if [ "$current" = "$version" ]; then
    echo "$name already points to version $version."
    continue
  fi
  revision="$(jq -er '.RevisionId' "$alias_file")"
  aws lambda update-alias \
    --function-name "$function_name" \
    --name live \
    --function-version "$version" \
    --revision-id "$revision" >/dev/null
  echo "$name now points to version $version."
done
