#!/usr/bin/env bash
# Recompute every stored bond yield through the yield-recompute function's live alias (LLD section
# 24.8). Run by the "Recompute yields" workflow only; agents never run it.
#
#   recompute_yields.sh FUNCTION_NAME [AFTER_ISIN]
#
# Invokes the function synchronously, batch after batch, passing each answer's nextIsin back until
# the answer says done. It stops, never retrying, when an invocation fails, when an answer has an
# unexpected shape, and when a batch is not done yet recomputed no bond: a bond's row lock was held
# past the function's 30-second lock timeout, so another attempt would only wait again.
set -euo pipefail

function_name="${1:?Pass the yield-recompute function name}"
after_isin="${2:-}"
max_batches="${MAX_BATCHES:-500}"

if [ -n "$after_isin" ] && ! [[ "$after_isin" =~ ^[A-Za-z0-9]{12}$ ]]; then
  echo "::error::after_isin must be 12 letters and digits, or empty to start from the beginning."
  exit 1
fi

invocation_file="$(mktemp)"
response_file="$(mktemp)"
trap 'rm -f "$invocation_file" "$response_file"' EXIT

next="$after_isin"
for ((batch = 1; batch <= max_batches; batch++)); do
  payload="$(jq -cn --arg after "$next" '{recomputeYields: {afterIsin: (if $after == "" then null else $after end)}}')"
  # The function's timeout is 900 s and a CLI retry would start a second run, so wait past the
  # timeout (restore and network time excluded) and never retry.
  if ! AWS_MAX_ATTEMPTS=1 aws lambda invoke \
    --cli-connect-timeout 10 \
    --cli-read-timeout 960 \
    --function-name "$function_name" \
    --qualifier live \
    --invocation-type RequestResponse \
    --cli-binary-format raw-in-base64-out \
    --payload "$payload" \
    "$response_file" >"$invocation_file"; then
    echo "::error::Batch $batch could not be invoked. Rerun with after_isin='${next}' (empty means from the beginning)."
    exit 1
  fi
  if ! jq -e '.StatusCode == 200 and (has("FunctionError") | not)' "$invocation_file" >/dev/null; then
    echo "::error::Batch $batch failed inside the function. Read its log group for 'Yield recompute failed', then rerun with after_isin='${next}' (empty means from the beginning)."
    exit 1
  fi
  if ! jq -e '
    (.done | type == "boolean") and (.isins | type == "number") and (.summaries | type == "number") and
    (.nextIsin == null or (.nextIsin | type == "string" and test("^[A-Za-z0-9]{12}$"))) and
    (.outcomes | type == "object")
  ' "$response_file" >/dev/null; then
    echo "::error::Batch $batch answered in an unexpected shape. Rerun with after_isin='${next}' (empty means from the beginning)."
    exit 1
  fi

  done_flag="$(jq -r '.done' "$response_file")"
  isins="$(jq -r '.isins' "$response_file")"
  summaries="$(jq -r '.summaries' "$response_file")"
  returned="$(jq -r '.nextIsin // ""' "$response_file")"
  echo "Batch $batch: done=$done_flag isins=$isins summaries=$summaries nextIsin=${returned:-none} outcomes=$(jq -c '.outcomes' "$response_file")"

  if [ "$done_flag" = true ]; then
    echo "Recompute finished."
    exit 0
  fi
  if [ "$isins" -eq 0 ]; then
    # The answer names no blocked bond, so the log does: it is the isin of the WARN event.
    echo "::error::A batch recomputed no bond and is not done: a bond's row lock was held beyond the 30-second lock timeout. Find the blocked ISIN in the function's log group under 'Yield recompute lock timeout' (isin), wait for the publication holding it to finish, then rerun with after_isin='${next}' (empty means from the beginning)."
    exit 1
  fi
  if [ -z "$returned" ]; then
    echo "::error::Batch $batch is not done but names no nextIsin. Rerun with after_isin='${next}' (empty means from the beginning)."
    exit 1
  fi
  next="$returned"
done

echo "::error::Stopped after $max_batches batches without finishing. Rerun with after_isin='${next}'."
exit 1
