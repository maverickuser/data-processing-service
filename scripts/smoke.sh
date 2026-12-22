#!/usr/bin/env bash
# Smoke cases S-01, S-02 and S-06 to S-08 (testing strategy): the deployed API answers and reaches
# PostgreSQL, and the screener routes exist behind their origin check. Requests are unsigned, carry
# no origin secret, and need no AWS credentials. Nothing is created or asserted about data.
set -euo pipefail

base_url="${1:?Pass the deployed base URL, such as https://processing.kagent.app}"
base_url="${base_url%/}"
attempts="${SMOKE_ATTEMPTS:-5}"
delay="${SMOKE_RETRY_DELAY_SECONDS:-10}"
body_file="$(mktemp)"
header_file="$(mktemp)"
trap 'rm -f "$body_file" "$header_file"' EXIT

# Prints "<status> <content type>" and leaves the body in $body_file and the headers in $header_file. A connection failure or a 5xx
# is retried: right after a release, a cold function's first database connection can be slow.
request() {
  local attempt result=""
  for attempt in $(seq 1 "$attempts"); do
    if result="$(curl --silent --show-error --max-time 30 --output "$body_file" \
      --dump-header "$header_file" --write-out '%{http_code} %{content_type}' "$@")" && [ "${result%% *}" -lt 500 ]; then
      echo "$result"
      return 0
    fi
    echo "Attempt $attempt/$attempts: ${result:-no response}" >&2
    if [ "$attempt" -lt "$attempts" ]; then
      sleep "$delay"
    fi
  done
  echo "${result:-000 }"
}

failures=0

result="$(request "$base_url/v1/securities/INE000000Z06")"
if [ "${result%% *}" = 404 ] && [[ "${result#* }" == application/problem+json* ]] &&
  jq -e '.status == 404 and .code == "NOT_FOUND"' "$body_file" >/dev/null 2>&1; then
  echo "S-01 passed: unsigned read reached the database and answered 404 problem+json."
else
  echo "::error::S-01 failed: GET /v1/securities/INE000000Z06 answered '$result'"
  failures=$((failures + 1))
fi

result="$(request --request POST --header 'Content-Type: application/json' --data '{}' \
  "$base_url/v1/event-ingestions")"
if [ "${result%% *}" = 403 ]; then
  echo "S-02 passed: unsigned submission was rejected with 403."
else
  echo "::error::S-02 failed: unsigned POST /v1/event-ingestions answered '$result'"
  failures=$((failures + 1))
fi

# Prints the response's Cache-Control values, one per line, lowercased.
cache_control() {
  tr -d '\r' < "$header_file" | sed -n 's/^[Cc][Aa][Cc][Hh][Ee]-[Cc][Oo][Nn][Tt][Rr][Oo][Ll]: *//p' |
    tr '[:upper:]' '[:lower:]'
}

# A 403 problem with the origin check's code, kept by no cache.
refused_by_origin_check() {
  local result="$1"
  [ "${result%% *}" = 403 ] && [[ "${result#* }" == application/problem+json* ]] &&
    jq -e '.status == 403 and .code == "FORBIDDEN"' "$body_file" >/dev/null 2>&1 &&
    [ "$(cache_control)" = no-store ]
}

result="$(request "$base_url/v1/screener/facets")"
if refused_by_origin_check "$result"; then
  echo "S-06 passed: the screener route exists and refused a request without the origin header with a no-store 403."
else
  echo "::error::S-06 failed: GET /v1/screener/facets without the origin header answered '$result'"
  failures=$((failures + 1))
fi

# An invalid parameter with a wrong origin value: the origin check must answer before validation.
result="$(request --header 'X-Screener-Origin-Secret: smoke-wrong-origin-value' \
  "$base_url/v1/screener/bonds?ratingGrade=NONE")"
if refused_by_origin_check "$result"; then
  echo "S-07 passed: a wrong origin header was refused with 403 before the invalid parameter."
else
  echo "::error::S-07 failed: GET /v1/screener/bonds?ratingGrade=NONE with a wrong origin header answered '$result'"
  failures=$((failures + 1))
fi

# The position route (decision 0025) is deployed behind the origin check.
result="$(request "$base_url/v1/screener/bonds/INE000000Z06/position")"
if refused_by_origin_check "$result"; then
  echo "S-08 passed: the position route exists and refused a request without the origin header with a no-store 403."
else
  echo "::error::S-08 failed: GET /v1/screener/bonds/INE000000Z06/position without the origin header answered '$result'"
  failures=$((failures + 1))
fi

exit "$failures"
