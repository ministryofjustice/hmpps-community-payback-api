# Load testing tool for the API

This is a subproject inside the Community Payback API. Attempts to fold this into the main repo are non-trivial due to dependency concerns.

## How to use this tool

This tool is designed to run in github CI via an [action](https://github.com/ministryofjustice/hmpps-community-payback-api/actions/workflows/gatling_run.yml). The action can be manually triggered via workflow dispatch. The following settings are available for the workflow:

 * Which API should this run against
 * Optional fully-qualified simulation class to run. Use a class name here, e.g. uk.gov.justice.digital.hmpps.communitypayback.simulations.CommunityPaybackUserJourneysSimulation. If omitted, all simulations will be run.
 * How long to wait before starting the onslaught
 * Number of initial concurrent users
 * How many users to increase to over time
 * Number of seconds over which to increase the user count
 * The number of concurrent users to keep active per second
 * The time period in seconds over which peak load should be applied

## Running locally

There is a help script in the tools folder. [run_loadtest.sh](../tools/run_loadtest.sh). It needs kubectl and jq to be unstalled and configured to point at the target cluster. Run this from the root of the project.

Run it with `-h` to see the options:

```shell
$ ./tools/scripts/run_loadtest.sh -h
```

An example run command is:

```shell
./tools/scripts/run_loadtest.sh \
    --env dev \
    --nothing-for 5 \
    --at-once-users 1 \
    --ramp-users 180 \
    --ramp-users-during 90 \
    --constant-users-per-sec 2.0 \
    --constant-users-per-sec-during 200
```

These are the defaults, run against dev: 600 users over about 5 minutes
(1 at once, a 90 second ramp up to 2 new users a second, then 2 new users a second for 200 seconds).
Delius in dev can only take a limited load: the old defaults (20 at once, then 20 new users a second)
exhausted its database connections, so raise these with care.

## User journeys

Each journey in `simulations/journeys` replays the API calls the UIs make for one of their E2E tests.
They exist to put load on each endpoint, not to cover every scenario: E2E tests that hit the same
endpoints (for example 'attended' and 'not attended' outcomes) share one journey.
`CommunityPaybackUserJourneysSimulation` runs them all together.

| Journey | UI E2E tests | Endpoints it adds |
|---|---|---|
| CaseAdminGroupSessionsJourneySimulation | group-placements/update_appointment* | sessions search, session view, appointment update |
| CaseAdminBulkUpdateGroupSessionJourneySimulation | group-placements/bulk_update_* | team supervisors, team projects, `PUT .../appointments/bulk` |
| CaseAdminIndividualPlacementJourneySimulation | individual-placements/update_individual_placement_appointment | individual projects, appointment update |
| CaseAdminCreateAppointmentJourneySimulation | people/create_appointment, people/create_other_ete_appointment, */create_appointment | person appointments, `POST /admin/appointments` |
| CaseAdminAppointmentFilesJourneySimulation | appointment-files/manage_appointment_files | document upload, list, download, delete |
| CaseAdminAdjustHoursJourneySimulation | people/add_adjustment | adjustments list, `POST .../adjustments` |
| CaseAdminOnlineLearningJourneySimulation | ete/course_completion_* | course completions, recommended selection, history, resolution |
| SupervisorGroupSessionJourneySimulation | supervisors UI record_* | common providers/teams/sessions, supervisor session and appointment update |

Journeys that write data: create appointment books a future appointment with no outcome, adjust hours
adds a 1 minute adjustment, and appointment files deletes the file it uploads.

## Recreate an E2E test

* start cp-stack
* clear existing logs
* run e2e tests in th ui package
* grab the logs in to a file (e2e.log)
* `grep "CommunityPaybackRequestLoggingFilter : Request data" e2e.log > e2e-request-data.log` > e2e-requests.log
* Use that new log to create a gatling feeder or modify an existing one.