#!/usr/bin/env bash
set -euo pipefail

# ------------------------------------------------------------------------------
# generate_loadtest_data.sh
#
# Builds the Gatling feeder CSVs from appointments created by the UI's load test seed data:
# GROUP (default): seed_data/load_test.yml
# INDIVIDUAL:      seed_data/load_test_individual_placements.yml
#
#   group-sessions-data.csv             one row per appointment (case admin group sessions)
#   supervisor-group-sessions-data.csv  one row per appointment (supervisor)
#   group-session-dates-data.csv        one row per session     (bulk update)
#   create-appointment-data.csv         one row per person      (create appointment): their project and their
#                                       most recent session date before today, so new appointments are booked
#                                       in the past, on a day the project runs and within its dates
#   ete-course-completions-data.csv     one row per unresolved load test course completion (online learning),
#                                       each given one of the same people, projects and session dates
#
# With --project-type-group INDIVIDUAL, writes only:
#   individual-placements-data.csv      one row per individual placement appointment
#
# Journeys sharing a feeder also share appointments. Run those journeys one at a time,
# or they'll conflict (409) over the same appointments. Group runs leave the individual feeder untouched.
#
# The course completions come from load-test-course-completions.sql (in the docs project): unresolved
# events in the North Essex PDU whose last names start with 'Loadtest'. If there are none, the ETE file
# is left as it is.
#
# It finds the load test projects by name, then fetches all their appointments in a date range
# in one paged request, so it makes only a handful of API calls. The sessions are the distinct
# project and date pairs of those appointments.
#
# Only appointments that have already started are included: the load tests record
# 'attended - complied', which the API rejects for appointments that haven't started yet.
#
# Requirements:
#   - kubectl pointing at the cluster (to read the UI client credentials), unless you pass
#     --client-id/--client-secret or --token
#   - curl and jq
#
# Usage examples (from tools/scripts in the API repo it can be run from any folder):
#   ./tools/scripts/generate_loadtest_data.sh
#   ./tools/scripts/generate_loadtest_data.sh --from 2026-12-01 --to 2026-12-07
#   ./tools/scripts/generate_loadtest_data.sh --team-code N56CPB --supervisor-code N56CPBU
#   ./tools/scripts/generate_loadtest_data.sh --project-type-group INDIVIDUAL
# ------------------------------------------------------------------------------

# ---------- defaults (you can override via flags) ----------
ENV_NAME="dev"
PROVIDER_CODE="N56"
TEAM_NAME="CPB Automated Test Team"
TEAM_CODE=""                               # looked up from TEAM_NAME if empty
SUPERVISOR_CODE=""                         # the team's unallocated supervisor if empty
PROJECT_TYPE_GROUP="GROUP"
PROJECT_PREFIX=""                          # default prefix depends on the project type group
FROM_DATE=""                               # default: 7 days ago
TO_DATE=""                                 # default: today
USERNAME="CPBTestCaseAdmin1"
ETE_PDU_NAME="North Essex"                 # community campus PDU of the load test course completions
ETE_LAST_NAME_PREFIX="Loadtest"            # last names given by load-test-course-completions.sql
OUTPUT_DIR=""                              # default: see below
CLIENT_ID=""
CLIENT_SECRET=""
TOKEN=""
API_URL=""                                 # default: https://community-payback-api-<env>.hmpps.service.justice.gov.uk
AUTH_URL=""                                # default: https://sign-in-<env>.hmpps.service.justice.gov.uk/auth

# The Gatling data folder. When this script is in the API repo's tools/scripts it's found from there,
# so the script can be run from any folder; otherwise it's relative to the current folder.
DATA_DIR_IN_REPO="gatling/src/gatling/resources/data"
SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
if [[ -d "${SCRIPT_DIR}/../../${DATA_DIR_IN_REPO}" ]]; then
  DEFAULT_OUTPUT_DIR="$(cd "${SCRIPT_DIR}/../../${DATA_DIR_IN_REPO}" && pwd)"
else
  DEFAULT_OUTPUT_DIR="${DATA_DIR_IN_REPO}"
fi

# ---------- helpers ----------
die() { echo "Error: $*" >&2; exit 1; }
have() { command -v "$1" >/dev/null 2>&1; }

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

# Date arithmetic that works with both macOS (BSD) and Linux (GNU) date
days_ago() {
  date -v-"$1"d +%F 2>/dev/null || date -d "$1 days ago" +%F
}

usage() {
  cat <<EOF
Usage: generate_loadtest_data.sh [options]

Options:
  --env <name>               Environment (dev, preprod). Default: ${ENV_NAME}
  --from <YYYY-MM-DD>        First session date to include. Default: 7 days ago
  --to <YYYY-MM-DD>          Last session date to include. Default: today
  --provider-code <code>     Default: ${PROVIDER_CODE}
  --team-name <name>         Used to look up the team code. Default: "${TEAM_NAME}"
  --team-code <code>         Skip the team lookup
  --supervisor-code <code>   Default: the team's unallocated supervisor
  --project-type-group <g>   GROUP (default) or INDIVIDUAL; individual mode writes only the individual feeder
  --project-prefix <text>    Project name prefix. Default: "Load test group session" or "Load test individual placement"
  --username <name>          Case admin user to make the requests as. Default: ${USERNAME}
  --ete-pdu-name <name>      PDU of the load test course completions. Default: "${ETE_PDU_NAME}"
  --ete-last-name-prefix <t> Last name prefix of the load test course completions. Default: "${ETE_LAST_NAME_PREFIX}"
  --output-dir <dir>         Where to write the CSVs. Default: ${DEFAULT_OUTPUT_DIR}
  --client-id <id>           Optional: skip reading the client credentials from Kubernetes
  --client-secret <secret>   Optional: skip reading the client credentials from Kubernetes
  --token <token>            Optional: use this access token instead of fetching one
  --api-url <url>            Optional: override the API URL
  --auth-url <url>           Optional: override the HMPPS Auth URL
  -h, --help                 Show this help and exit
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
    --supervisor-code) SUPERVISOR_CODE="${2:-}"; shift 2 ;;
    --project-type-group) PROJECT_TYPE_GROUP="${2:-}"; shift 2 ;;
    --project-prefix) PROJECT_PREFIX="${2:-}"; shift 2 ;;
    --username) USERNAME="${2:-}"; shift 2 ;;
    --ete-pdu-name) ETE_PDU_NAME="${2:-}"; shift 2 ;;
    --ete-last-name-prefix) ETE_LAST_NAME_PREFIX="${2:-}"; shift 2 ;;
    --output-dir) OUTPUT_DIR="${2:-}"; shift 2 ;;
    --client-id) CLIENT_ID="${2:-}"; shift 2 ;;
    --client-secret) CLIENT_SECRET="${2:-}"; shift 2 ;;
    --token) TOKEN="${2:-}"; shift 2 ;;
    --api-url) API_URL="${2:-}"; shift 2 ;;
    --auth-url) AUTH_URL="${2:-}"; shift 2 ;;
    -h|--help) usage; exit 0 ;;
    *) usage; die "Unknown option: $1" ;;
  esac
done

case "$PROJECT_TYPE_GROUP" in
  GROUP) [[ -n "$PROJECT_PREFIX" ]] || PROJECT_PREFIX="Load test group session" ;;
  INDIVIDUAL) [[ -n "$PROJECT_PREFIX" ]] || PROJECT_PREFIX="Load test individual placement" ;;
  *) die "--project-type-group must be GROUP or INDIVIDUAL" ;;
esac

have curl || die "curl is required"
have jq || die "jq is required"

[[ -n "$FROM_DATE" ]] || FROM_DATE="$(days_ago 7)"
[[ -n "$TO_DATE" ]] || TO_DATE="$(date +%F)"
[[ -n "$OUTPUT_DIR" ]] || OUTPUT_DIR="$DEFAULT_OUTPUT_DIR"
[[ -n "$API_URL" ]] || API_URL="https://community-payback-api-${ENV_NAME}.hmpps.service.justice.gov.uk"
[[ -n "$AUTH_URL" ]] || AUTH_URL="https://sign-in-${ENV_NAME}.hmpps.service.justice.gov.uk/auth"
[[ -d "$OUTPUT_DIR" ]] || die "Output directory ${OUTPUT_DIR} not found (run this from the API repo root, or pass --output-dir)"

NOW_DATE="$(date +%F)"
NOW_TIME="$(date +%H:%M:%S)"

# ---------- access token ----------
if [[ -z "$TOKEN" ]]; then
  if [[ -z "$CLIENT_ID" || -z "$CLIENT_SECRET" ]]; then
    have kubectl || die "kubectl is required unless you pass --client-id/--client-secret or --token"
    NAMESPACE="hmpps-community-payback-${ENV_NAME}"
    SECRET_NAME="hmpps-community-payback-ui-client-creds"
    echo "Fetching client credentials from Kubernetes: ns=${NAMESPACE}, secret=${SECRET_NAME} ..."
    SECRET_JSON="$(kubectl -n "${NAMESPACE}" get secret "${SECRET_NAME}" -o json)"
    CLIENT_ID="$(echo "$SECRET_JSON" | jq -r '.data["CLIENT_CREDS_CLIENT_ID"]' | base64 --decode)"
    CLIENT_SECRET="$(echo "$SECRET_JSON" | jq -r '.data["CLIENT_CREDS_CLIENT_SECRET"]' | base64 --decode)"
    [[ -n "$CLIENT_ID" && -n "$CLIENT_SECRET" ]] || die "Client credentials missing in secret ${SECRET_NAME}"
  fi

  echo "Getting an access token for ${USERNAME} ..."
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
  # Join the pages' arrays into one
  printf '%s' "$pages" | jq -c -s 'add // []'
}

# ---------- team and supervisor ----------
if [[ -z "$TEAM_CODE" ]]; then
  TEAM_CODE="$(api_get "/admin/providers/${PROVIDER_CODE}/teams" \
    | jq -r --arg name "$TEAM_NAME" '[.providers[] | select(.name == $name) | .code][0] // empty')"
  [[ -n "$TEAM_CODE" ]] || die "No team named \"${TEAM_NAME}\" in provider ${PROVIDER_CODE}"
fi
echo "Team: ${TEAM_NAME} (${TEAM_CODE})"

if [[ -z "$SUPERVISOR_CODE" ]]; then
  SUPERVISOR_CODE="$(api_get "/admin/providers/${PROVIDER_CODE}/teams/${TEAM_CODE}/supervisors" \
    | jq -r '([.supervisors[] | select(.unallocated)] + .supervisors)[0].code // empty')"
  [[ -n "$SUPERVISOR_CODE" ]] || die "No supervisors found for team ${TEAM_CODE}"
fi
echo "Supervisor: ${SUPERVISOR_CODE}"

# ---------- the load test projects ----------
# activeOnly=false: the seeder's projects end a week after seeding, and their appointments are still needed after that
echo "Finding the team's \"${PROJECT_PREFIX}\" projects ..."
PROJECT_CODES="$(api_get_all_pages "/admin/providers/${PROVIDER_CODE}/teams/${TEAM_CODE}/projects" \
  --data-urlencode "projectTypeGroup=${PROJECT_TYPE_GROUP}" --data-urlencode "activeOnly=false" \
  | jq -r --arg prefix "$PROJECT_PREFIX" '[.[] | select(.projectName | startswith($prefix)) | .projectCode] | unique | .[]')"

[[ -n "$PROJECT_CODES" ]] || die "No ${PROJECT_TYPE_GROUP} placement projects starting \"${PROJECT_PREFIX}\" in team ${TEAM_CODE}"
echo "Found $(echo "$PROJECT_CODES" | wc -l | tr -d ' ') projects"

# ---------- all their appointments ----------
PROJECT_ARGS=()
while IFS= read -r code; do
  PROJECT_ARGS+=(--data-urlencode "projectCodes=${code}")
done <<<"$PROJECT_CODES"

echo "Fetching their appointments from ${FROM_DATE} to ${TO_DATE} ..."
APPOINTMENTS="$(api_get_all_pages "/admin/appointments" "${PROJECT_ARGS[@]}" \
  --data-urlencode "fromDate=${FROM_DATE}" --data-urlencode "toDate=${TO_DATE}" \
  --data-urlencode "sort=date,asc")"

# Only appointments that have already started: in the past, or today after their start time
STARTED="$(jq -c --arg today "$NOW_DATE" --arg now "$NOW_TIME" '
  [.[] | select(.date < $today or (.date == $today and .startTime <= $now))]
  | sort_by(.projectCode, .date, .offender.crn)' <<<"$APPOINTMENTS")"

TOTAL_COUNT="$(jq length <<<"$APPOINTMENTS")"
STARTED_COUNT="$(jq length <<<"$STARTED")"
[[ "$STARTED_COUNT" -gt 0 ]] || die "None of the ${TOTAL_COUNT} appointments have started yet (the load tests need appointments from today after their start time, or earlier)"

# ---------- write the CSVs ----------
APPOINTMENT_CSV="$(jq -r --arg provider "$PROVIDER_CODE" --arg team "$TEAM_CODE" --arg supervisor "$SUPERVISOR_CODE" '
  (["providerCode", "teamCode", "projectCode", "appointmentId", "sessionDate", "supervisorCode", "crn"] | @csv),
  (.[] | [$provider, $team, .projectCode, .id, .date, $supervisor, .offender.crn] | @csv)
' <<<"$STARTED" | tr -d '"')"

if [[ "$PROJECT_TYPE_GROUP" == "INDIVIDUAL" ]]; then
  echo "$APPOINTMENT_CSV" > "${OUTPUT_DIR}/individual-placements-data.csv"
  echo "Wrote ${STARTED_COUNT} appointments to ${OUTPUT_DIR}/individual-placements-data.csv"
  if [[ "$STARTED_COUNT" -lt "$TOTAL_COUNT" ]]; then
    echo "  (left out $((TOTAL_COUNT - STARTED_COUNT)) appointments that haven't started yet)"
  fi
  exit 0
fi

# One row per person, with their most recent session on each project they're allocated to: before today
# where there is one (the create appointment journey records an outcome, so the new appointment must be
# in the past), otherwise today's
PERSON_CSV="$(jq -r --arg provider "$PROVIDER_CODE" --arg team "$TEAM_CODE" --arg supervisor "$SUPERVISOR_CODE" --arg today "$NOW_DATE" '
  (["providerCode", "teamCode", "projectCode", "sessionDate", "supervisorCode", "crn"] | @csv),
  (group_by([.offender.crn, .projectCode])
    | map((map(select(.date < $today)) | max_by(.date)) // max_by(.date))
    | sort_by(.projectCode, .offender.crn)
    | .[] | [$provider, $team, .projectCode, .date, $supervisor, .offender.crn] | @csv)
' <<<"$STARTED" | tr -d '"')"
PERSON_COUNT=$(($(echo "$PERSON_CSV" | wc -l) - 1))

SESSION_CSV="$(jq -r --arg provider "$PROVIDER_CODE" --arg team "$TEAM_CODE" --arg supervisor "$SUPERVISOR_CODE" '
  (["providerCode", "teamCode", "projectCode", "sessionDate", "supervisorCode"] | @csv),
  (unique_by([.projectCode, .date]) | sort_by(.date, .projectCode) | .[] | [$provider, $team, .projectCode, .date, $supervisor] | @csv)
' <<<"$STARTED" | tr -d '"')"

# ---------- course completions for the online learning journey ----------
echo "Finding unresolved \"${ETE_LAST_NAME_PREFIX}\" course completions in ${ETE_PDU_NAME} ..."
ETE_PDU_ID="$(api_get "/common/references/community-campus-pdus" \
  | jq -r --arg name "$ETE_PDU_NAME" '[.pdus[] | select(.name == $name) | .id][0] // empty')"
[[ -n "$ETE_PDU_ID" ]] || die "No community campus PDU named \"${ETE_PDU_NAME}\""

COURSE_COMPLETIONS="$(api_get_all_pages "/admin/providers/${PROVIDER_CODE}/course-completions" \
  --data-urlencode "pduId=${ETE_PDU_ID}" --data-urlencode "resolutionStatus=Unresolved" \
  --data-urlencode "sort=completionDateTime,asc" \
  | jq -c --arg prefix "$ETE_LAST_NAME_PREFIX" '[.[] | select(.lastName | startswith($prefix))]')"
ETE_COUNT="$(jq length <<<"$COURSE_COMPLETIONS")"

# Each course completion gets the next appointment's person, project and session date, round-robin.
# appointmentId is left empty so each resolution creates a new appointment.
# (passed to jq as files: 600 course completions can be too big for a command line argument)
WORK_DIR="$(mktemp -d)"
trap 'rm -rf "$WORK_DIR"' EXIT
printf '%s' "$COURSE_COMPLETIONS" > "${WORK_DIR}/completions.json"
printf '%s' "$STARTED" > "${WORK_DIR}/appointments.json"
ETE_CSV="$(jq -r -n --slurpfile completions "${WORK_DIR}/completions.json" --slurpfile appointments "${WORK_DIR}/appointments.json" \
  --arg provider "$PROVIDER_CODE" --arg team "$TEAM_CODE" --arg pdu "$ETE_PDU_ID" '
  $appointments[0] as $appointments
  | (["courseCompletionId", "pduId", "providerCode", "teamCode", "projectCode", "appointmentId", "sessionDate", "crn"] | @csv),
  ($completions[0] | to_entries[] | .key as $i | $appointments[$i % ($appointments | length)] as $a
    | [.value.id, $pdu, $provider, $team, $a.projectCode, "", $a.date, $a.offender.crn] | @csv)
' | tr -d '"')"

echo "$APPOINTMENT_CSV" > "${OUTPUT_DIR}/group-sessions-data.csv"
echo "$APPOINTMENT_CSV" > "${OUTPUT_DIR}/supervisor-group-sessions-data.csv"
echo "$SESSION_CSV" > "${OUTPUT_DIR}/group-session-dates-data.csv"
echo "$PERSON_CSV" > "${OUTPUT_DIR}/create-appointment-data.csv"
if [[ "$ETE_COUNT" -gt 0 ]]; then
  echo "$ETE_CSV" > "${OUTPUT_DIR}/ete-course-completions-data.csv"
fi

SESSION_COUNT=$(($(echo "$SESSION_CSV" | wc -l) - 1))

echo
echo "Wrote to ${OUTPUT_DIR}:"
echo "  group-sessions-data.csv             ${STARTED_COUNT} appointments"
echo "  supervisor-group-sessions-data.csv  ${STARTED_COUNT} appointments"
echo "  group-session-dates-data.csv        ${SESSION_COUNT} sessions"
echo "  create-appointment-data.csv         ${PERSON_COUNT} people"
if [[ "$ETE_COUNT" -gt 0 ]]; then
  echo "  ete-course-completions-data.csv     ${ETE_COUNT} course completions"
else
  echo "  ete-course-completions-data.csv     not changed: no unresolved \"${ETE_LAST_NAME_PREFIX}\" course completions in ${ETE_PDU_NAME}"
fi
if [[ "$STARTED_COUNT" -lt "$TOTAL_COUNT" ]]; then
  echo "  (left out $((TOTAL_COUNT - STARTED_COUNT)) appointments that haven't started yet)"
fi

# ---------- warn if there isn't enough data to avoid 409s at the April '600' rate ----------
[[ "$STARTED_COUNT" -ge 75 ]] || echo "Warning: fewer than 75 appointments; the supervisor journey may get 409s at 2 users a second" >&2
[[ "$SESSION_COUNT" -ge 25 ]] || echo "Warning: fewer than 25 sessions; the bulk update journey may get 409s at 2 users a second" >&2
[[ "$ETE_COUNT" -eq 0 || "$ETE_COUNT" -ge 600 ]] || echo "Warning: fewer than 600 course completions; the online learning journey gets 409s once each has been resolved (re-run the SQL script before each load test)" >&2
