#!/usr/bin/env bash
# Reprocess stored source files, or list the ISINs to fetch again, through the source-reprocess
# function's live alias (LLD section 25.5, decision 0026). Run by the "Reprocess sources" workflow
# only; agents never run it. Never start a reprocess run between 20:00 and 22:00 IST (runbook step 3).
#
#   reprocess_sources.sh FUNCTION_NAME reprocess DATASET LABEL [AFTER_GROUP]
#   reprocess_sources.sh FUNCTION_NAME list-refetch
#
# Invokes the function synchronously, passing each answer's cursor back until the answer says done.
# The CLI never retries an invocation (AWS_MAX_ATTEMPTS=1) and waits past the function's 300-second
# timeout. TIME_BUDGET and CATCH_UP_LIMIT continue at once; LOCK_TIMEOUT and DATABASE_ERROR wait 30
# seconds and continue, failing after three in a row without a committed group; SEND_FAILED, a
# failed invocation or an answer of an unexpected shape fail, printing the last nextGroup.
# In list-refetch mode every listed ISIN is written, one per line, to REFETCH_FILE.
set -euo pipefail

function_name="${1:?Pass the source-reprocess function name}"
mode="${2:?Pass the mode: reprocess or list-refetch}"
max_invocations="${MAX_INVOCATIONS:-2000}"
sleep_command="${SLEEP:-sleep}"
refetch_file="${REFETCH_FILE:-refetch-isins.txt}"

invocation_file="$(mktemp)"
response_file="$(mktemp)"
trap 'rm -f "$invocation_file" "$response_file"' EXIT

# Invokes the live alias once with the payload; returns non-zero when the call or the function failed.
invoke() {
  # A CLI retry would start a second invocation, so it never retries, and it waits past the
  # function's 300-second timeout (restore and network time included).
  if ! AWS_MAX_ATTEMPTS=1 aws lambda invoke \
    --cli-connect-timeout 10 \
    --cli-read-timeout 360 \
    --function-name "$function_name" \
    --qualifier live \
    --invocation-type RequestResponse \
    --cli-binary-format raw-in-base64-out \
    --payload "$1" \
    "$response_file" >"$invocation_file"; then
    return 1
  fi
  jq -e '.StatusCode == 200 and (has("FunctionError") | not)' "$invocation_file" >/dev/null
}

case "$mode" in
  reprocess)
    dataset="${3:?Pass the dataset: BSE or NSDL}"
    label="${4:?Pass the label}"
    after_group="${5:-}"
    if [ "$dataset" != BSE ] && [ "$dataset" != NSDL ]; then
      echo "::error::dataset must be BSE or NSDL."
      exit 1
    fi
    if ! [[ "$label" =~ ^[a-z0-9-]{1,40}$ ]]; then
      echo "::error::label must be 1 to 40 characters of a-z, 0-9 and -."
      exit 1
    fi
    if [ "$dataset" = BSE ]; then group_form='^trade-date:[0-9]{4}-[0-9]{2}-[0-9]{2}$'; else group_form='^isin:[A-Z0-9]{12}$'; fi
    if [ -n "$after_group" ] && ! [[ "$after_group" =~ $group_form ]]; then
      echo "::error::after_group must be empty or a $dataset group (trade-date:YYYY-MM-DD for BSE, isin: and 12 upper-case letters or digits for NSDL)."
      exit 1
    fi

    next="$after_group"
    temporary_in_a_row=0
    for ((call = 1; call <= max_invocations; call++)); do
      payload="$(jq -cn --arg dataset "$dataset" --arg label "$label" --arg after "$next" \
        '{reprocessSources: {dataset: $dataset, label: $label, afterGroup: (if $after == "" then null else $after end)}}')"
      rerun="Rerun \"Reprocess sources\" with the same label and after_group='${next}' (empty means from the start), as the runbook says (LLD section 25.5, step 6)."
      if ! invoke "$payload"; then
        echo "::error::Invocation $call failed; read the function's log group for 'Reprocess batch failed'. Last nextGroup: '${next}'. $rerun"
        exit 1
      fi
      if ! jq -e '
        (.done | type == "boolean") and
        (.nextGroup == null or (.nextGroup | type == "string")) and
        ((.done and .stopReason == null and .nextGroup == null) or
         ((.done | not) and (.stopReason | IN("TIME_BUDGET", "CATCH_UP_LIMIT", "LOCK_TIMEOUT", "DATABASE_ERROR", "SEND_FAILED")))) and
        ([.admitted, .alreadyAdmitted, .previouslyFailed, .skipped, .unsent, .delivered] | all(type == "number"))
      ' "$response_file" >/dev/null; then
        echo "::error::Invocation $call answered in an unexpected shape. Last nextGroup: '${next}'. $rerun"
        exit 1
      fi

      stop_reason="$(jq -r '.stopReason // ""' "$response_file")"
      returned="$(jq -r '.nextGroup // ""' "$response_file")"
      echo "Invocation $call: $(jq -r '"done=\(.done) stopReason=\(.stopReason // "none") admitted=\(.admitted) alreadyAdmitted=\(.alreadyAdmitted) previouslyFailed=\(.previouslyFailed) skipped=\(.skipped) unsent=\(.unsent) delivered=\(.delivered)"' "$response_file") nextGroup=${returned:-none}"

      if [ -z "$stop_reason" ]; then
        echo "Reprocess finished."
        exit 0
      fi
      case "$stop_reason" in
        TIME_BUDGET | CATCH_UP_LIMIT)
          temporary_in_a_row=0
          ;;
        LOCK_TIMEOUT | DATABASE_ERROR)
          if [ "$returned" != "$next" ]; then
            temporary_in_a_row=1
          else
            temporary_in_a_row=$((temporary_in_a_row + 1))
          fi
          if [ "$temporary_in_a_row" -ge 3 ]; then
            echo "::error::Three temporary failures ($stop_reason) in a row without a committed group. Last nextGroup: '${returned}'. Rerun \"Reprocess sources\" with the same label and after_group='${returned}' (empty means from the start), as the runbook says (LLD section 25.5, step 6)."
            exit 1
          fi
          echo "Temporary failure $stop_reason; waiting 30 seconds."
          "$sleep_command" 30
          ;;
        SEND_FAILED)
          echo "::error::An event could not be sent to the processing queue (SEND_FAILED). Last nextGroup: '${returned}'. Rerun \"Reprocess sources\" with the same label and after_group='${returned}' as soon as the queue accepts sends, and before the next 22:00 IST sweep (LLD section 25.5, runbook step 6)."
          exit 1
          ;;
      esac
      next="$returned"
    done
    echo "::error::Stopped after $max_invocations invocations without finishing. Last nextGroup: '${next}'. Rerun with after_group='${next}'."
    exit 1
    ;;

  list-refetch)
    : >"$refetch_file"
    next=""
    for ((call = 1; call <= max_invocations; call++)); do
      payload="$(jq -cn --arg after "$next" '{listRefetch: {afterIsin: (if $after == "" then null else $after end)}}')"
      if ! invoke "$payload"; then
        echo "::error::Invocation $call failed; read the function's log group for 'Reprocess batch failed', then run the list again."
        exit 1
      fi
      if ! jq -e '
        (.done | type == "boolean") and
        (.isins | type == "array" and all(type == "string" and test("^[A-Z0-9]{12}$"))) and
        ((.done and .nextIsin == null) or
         ((.done | not) and (.nextIsin | type == "string" and test("^[A-Z0-9]{12}$"))))
      ' "$response_file" >/dev/null; then
        echo "::error::Invocation $call answered in an unexpected shape; run the list again."
        exit 1
      fi
      jq -r '.isins[]' "$response_file" >>"$refetch_file"
      echo "Invocation $call: isins=$(jq -r '.isins | length' "$response_file") done=$(jq -r '.done' "$response_file")"
      if [ "$(jq -r '.done' "$response_file")" = true ]; then
        echo "Refetch list finished: $(wc -l <"$refetch_file" | tr -d ' ') ISINs in $refetch_file."
        exit 0
      fi
      next="$(jq -r '.nextIsin' "$response_file")"
    done
    echo "::error::Stopped after $max_invocations invocations without finishing; run the list again."
    exit 1
    ;;

  *)
    echo "::error::mode must be reprocess or list-refetch."
    exit 1
    ;;
esac
