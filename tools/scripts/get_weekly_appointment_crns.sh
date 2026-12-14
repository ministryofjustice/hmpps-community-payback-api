#!/usr/bin/env bash
set -euo pipefail

# ------------------------------------------------------------------------------
# get_weekly_appointment_crns.sh
#
# Prints the distinct CRNs that have an appointment this week (Monday to Sunday, or a date range
# you choose) in a team's projects.
# Defaults to provider N56 and team "CPB Automated Test Team".
#
# It finds the team's projects, then fetches all their appointments in the date range in one
# paged request, so it makes only a handful of API calls.
#
# Requirements:
#   - kubectl pointing at the cluster (to read the UI client credentials), unless you pass
#     --client-id/--client-secret or --token
#   - curl and jq
#
# Usage examples (can be run from any folder):
#   ./tools/scripts/get_weekly_appointment_crns.sh
#   ./tools/scripts/get_weekly_appointment_crns.sh --from 2026-12-01 --to 2026-12-07
#   ./tools/scripts/get_weekly_appointment_crns.sh --output-file crns.txt
#   ./tools/scripts/get_weekly_appointment_crns.sh --project-type-group GROUP
#
# Progress messages go to stderr, so stdout holds only the CRNs (one per line).
# ------------------------------------------------------------------------------

# ---------- defaults (you can override via flags) ----------
ENV_NAME="dev"
PROVIDER_CODE="N56"
TEAM_NAME="CPB Automated Test Team"
TEAM_CODE=""                               # looked up from TEAM_NAME if empty
PROJECT_TYPE_GROUPS=""                     # comma separated; default: all of them
FROM_DATE=""                               # default: Monday of this week
TO_DATE=""                                 # default: Sunday of this week
USERNAME="CPBTestCaseAdmin1"
OUTPUT_FILE=""                             # default: print to stdout only
CLIENT_ID=""
CLIENT_SECRET=""
TOKEN=""
API_URL=""                                 # default: https://community-payback-api-<env>.hmpps.service.justice.gov.uk
AUTH_URL=""                                # default: https://sign-in-<env>.hmpps.service.justice.gov.uk/auth
ALL_PROJECT_TYPE_GROUPS="ETE,OTHER_ETE,GROUP,INDIVIDUAL,INDUCTION"

# ---------- helpers ----------
die() { echo "Error: $*" >&2; exit 1; }
have() { command -v "$1" >/dev/null 2>&1; }
log() { echo "$*" >&2; }

# Runs curl and prints the response body, or stops with the HTTP status and the start of the body
# if the request fails, doesn't return 2xx, or doesn't return JSON. Works with older curl versions.
http_json() {
  local description="$1"; shift
  local output status body
  output="$(curl -sS -w $'\n%{http_code}' "$@")" || die "${description}: request failed (see the curl error above)"
  status="${output##*$'\n'}"
  body="${output%$'\n'*}"
  if [[ "$status" != 2* ]]; then
    die "${description}: HTTP ${status}: $(printf '%s' "$body" | head -c 500)"
  fi
  if ! jq -e . >/dev/null 2>&1 <<<"$body"; then
    die "${description}: the response wasn't JSON: $(printf '%s' "$body" | head -c 500)"
  fi
  printf '%s\n' "$body"
}

usage() {
  cat <<EOF
Usage: get_weekly_appointment_crns.sh [options]

Options:
  --env <name>                 Environment (dev, preprod). Default: ${ENV_NAME}
  --from <YYYY-MM-DD>          First appointment date to include. Default: Monday of this week
  --to <YYYY-MM-DD>            Last appointment date to include. Default: Sunday of this week
  --provider-code <code>       Default: ${PROVIDER_CODE}
  --team-name <name>           Used to look up the team code. Default: "${TEAM_NAME}"
  --team-code <code>           Skip the team lookup
  --project-type-group <g>     Comma separated project type groups to include. Default: ${ALL_PROJECT_TYPE_GROUPS}
  --username <name>            Case admin user to make the requests as. Default: ${USERNAME}
  --output-file <file>         Also write the CRNs to this file
  --client-id <id>             Optional: skip reading the client credentials from Kubernetes
  --client-secret <secret>     Optional: skip reading the client credentials from Kubernetes
  --token <token>              Optional: use this access token instead of fetching one
  --api-url <url>              Optional: override the API URL
  --auth-url <url>             Optional: override the HMPPS Auth URL
  -h, --help                   Show this help and exit
EOF
}

# ---------- parse args ----------
while [[ $# -gt 0 ]]; do
  case "$1" in
    --env) ENV_NAME="${2:-}"; shift 2 ;;
    --from) FROM_DATE="${2:-}"; shift 2 ;;
    --to) TO_DATE="${2:-}"; shift 2 ;;
    --provider-code) PROVIDER_CODE="${2:-}"; shift 2 ;;
    --team-name) TEAM_NAME="${2:-}"; shift 2 ;;
    --team-code) TEAM_CODE="${2:-}"; shift 2 ;;
    --project-type-group) PROJECT_TYPE_GROUPS="${2:-}"; shift 2 ;;
    --username) USERNAME="${2:-}"; shift 2 ;;
    --output-file) OUTPUT_FILE="${2:-}"; shift 2 ;;
    --client-id) CLIENT_ID="${2:-}"; shift 2 ;;
    --client-secret) CLIENT_SECRET="${2:-}"; shift 2 ;;
    --token) TOKEN="${2:-}"; shift 2 ;;
    --api-url) API_URL="${2:-}"; shift 2 ;;
    --auth-url) AUTH_URL="${2:-}"; shift 2 ;;
    -h|--help) usage; exit 0 ;;
    *) usage >&2; die "Unknown option: $1" ;;
  esac
done

have curl || die "curl is required"
have jq || die "jq is required"

[[ -n "$PROJECT_TYPE_GROUPS" ]] || PROJECT_TYPE_GROUPS="$ALL_PROJECT_TYPE_GROUPS"
# Prints the date <days> days from today (negative for the past); works with both BSD (macOS) and GNU date
date_offset() {
  date -v"$(printf '%+d' "$1")"d +%F 2>/dev/null || date -d "$1 days" +%F
}

DAYS_SINCE_MONDAY=$(($(date +%u) - 1))
[[ -n "$FROM_DATE" ]] || FROM_DATE="$(date_offset $((-DAYS_SINCE_MONDAY)))"
[[ -n "$TO_DATE" ]] || TO_DATE="$(date_offset $((6 - DAYS_SINCE_MONDAY)))"
[[ -n "$API_URL" ]] || API_URL="https://community-payback-api-${ENV_NAME}.hmpps.service.justice.gov.uk"
[[ -n "$AUTH_URL" ]] || AUTH_URL="https://sign-in-${ENV_NAME}.hmpps.service.justice.gov.uk/auth"

# ---------- access token ----------
if [[ -z "$TOKEN" ]]; then
  if [[ -z "$CLIENT_ID" || -z "$CLIENT_SECRET" ]]; then
    have kubectl || die "kubectl is required unless you pass --client-id/--client-secret or --token"
    NAMESPACE="hmpps-community-payback-${ENV_NAME}"
    SECRET_NAME="hmpps-community-payback-ui-client-creds"
    log "Fetching client credentials from Kubernetes: ns=${NAMESPACE}, secret=${SECRET_NAME} ..."
    SECRET_JSON="$(kubectl -n "${NAMESPACE}" get secret "${SECRET_NAME}" -o json)"
    CLIENT_ID="$(echo "$SECRET_JSON" | jq -r '.data["CLIENT_CREDS_CLIENT_ID"]' | base64 --decode)"
    CLIENT_SECRET="$(echo "$SECRET_JSON" | jq -r '.data["CLIENT_CREDS_CLIENT_SECRET"]' | base64 --decode)"
    [[ -n "$CLIENT_ID" && -n "$CLIENT_SECRET" ]] || die "Client credentials missing in secret ${SECRET_NAME}"
  fi

  log "Getting an access token for ${USERNAME} ..."
  TOKEN_RESPONSE="$(http_json "Getting an access token from ${AUTH_URL}" -X POST "${AUTH_URL}/oauth/token" \
    -H 'Content-Type: application/x-www-form-urlencoded' \
    -u "${CLIENT_ID}:${CLIENT_SECRET}" \
    -d "grant_type=client_credentials" \
    -d "username=${USERNAME}")"
  TOKEN="$(jq -r '.access_token // empty' <<<"$TOKEN_RESPONSE")"
  [[ -n "$TOKEN" && "$TOKEN" != "null" ]] || die "Could not get an access token"
fi

api_get() {
  http_json "GET $1" -G "${API_URL}$1" -H "Authorization: Bearer ${TOKEN}" -H "Accept: application/json" "${@:2}"
}

# Fetches every page of a paged endpoint and prints all the 'content' items as one JSON array
api_get_all_pages() {
  local path="$1"; shift
  local page=0 total_pages=1 response pages=""
  while [[ $page -lt $total_pages ]]; do
    response="$(api_get "$path" "$@" --data-urlencode "page=${page}" --data-urlencode "size=200")" || exit 1
    jq -e '.content | type == "array"' >/dev/null 2>&1 <<<"$response" \
      || die "GET ${path}: expected a page of results with 'content', got: $(printf '%s' "$response" | head -c 500)"
    pages="${pages}$(jq -c '.content' <<<"$response")"$'\n'
    total_pages="$(jq -r '.page.totalPages // 1' <<<"$response")"
    page=$((page + 1))
  done
  printf '%s' "$pages" | jq -c -s 'add // []'
}

# ---------- team ----------
if [[ -z "$TEAM_CODE" ]]; then
  TEAM_CODE="$(api_get "/admin/providers/${PROVIDER_CODE}/teams" \
    | jq -r --arg name "$TEAM_NAME" '[.providers[] | select(.name == $name) | .code][0] // empty')"
  [[ -n "$TEAM_CODE" ]] || die "No team named \"${TEAM_NAME}\" in provider ${PROVIDER_CODE}"
fi
log "Team: ${TEAM_NAME} (${TEAM_CODE})"

# ---------- the team's projects ----------
# activeOnly=false so projects that have ended are still included
PROJECT_CODES=""
IFS=',' read -r -a GROUPS_TO_QUERY <<<"$PROJECT_TYPE_GROUPS"
for group in "${GROUPS_TO_QUERY[@]}"; do
  log "Finding the team's ${group} projects ..."
  CODES="$(api_get_all_pages "/admin/providers/${PROVIDER_CODE}/teams/${TEAM_CODE}/projects" \
    --data-urlencode "projectTypeGroup=${group}" --data-urlencode "activeOnly=false" \
    | jq -r '[.[].projectCode] | unique | .[]')"
  [[ -z "$CODES" ]] || PROJECT_CODES="${PROJECT_CODES}${CODES}"$'\n'
done
PROJECT_CODES="$(printf '%s' "$PROJECT_CODES" | sed '/^$/d' | sort -u)"

[[ -n "$PROJECT_CODES" ]] || die "No projects found in team ${TEAM_CODE} for: ${PROJECT_TYPE_GROUPS}"
log "Found $(echo "$PROJECT_CODES" | wc -l | tr -d ' ') projects"

# ---------- their appointments ----------
# The project codes go in the query string, so they're sent in batches to keep the URL short enough
BATCH_SIZE=20
log "Fetching appointments from ${FROM_DATE} to ${TO_DATE} ..."
# Each batch's CRNs are kept in files: the combined appointments can be too big for a command line argument
WORK_DIR="$(mktemp -d)"
trap 'rm -rf "$WORK_DIR"' EXIT
BATCH_NUMBER=0
PROJECT_ARGS=()
fetch_batch() {
  BATCH_NUMBER=$((BATCH_NUMBER + 1))
  api_get_all_pages "/admin/appointments" "${PROJECT_ARGS[@]}" \
    --data-urlencode "fromDate=${FROM_DATE}" --data-urlencode "toDate=${TO_DATE}" \
    | jq -r '.[].offender.crn | select(. != null)' > "${WORK_DIR}/crns-${BATCH_NUMBER}.txt"
  PROJECT_ARGS=()
}
while IFS= read -r code; do
  PROJECT_ARGS+=(--data-urlencode "projectCodes=${code}")
  if [[ ${#PROJECT_ARGS[@]} -ge $((BATCH_SIZE * 2)) ]]; then fetch_batch; fi
done <<<"$PROJECT_CODES"
if [[ ${#PROJECT_ARGS[@]} -gt 0 ]]; then fetch_batch; fi

APPOINTMENT_COUNT="$(cat "${WORK_DIR}"/crns-*.txt | wc -l | tr -d ' ')"
CRNS="$(cat "${WORK_DIR}"/crns-*.txt | sort -u)"
[[ -n "$CRNS" ]] || die "No appointments found from ${FROM_DATE} to ${TO_DATE} in team ${TEAM_CODE}"

log "Found ${APPOINTMENT_COUNT} appointments for $(echo "$CRNS" | wc -l | tr -d ' ') distinct CRNs"

if [[ -n "$OUTPUT_FILE" ]]; then
  echo "$CRNS" > "$OUTPUT_FILE"
  log "Wrote the CRNs to ${OUTPUT_FILE}"
fi

echo "$CRNS"
