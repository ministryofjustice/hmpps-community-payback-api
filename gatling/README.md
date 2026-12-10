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
    --simulation uk.gov.justice.digital.hmpps.communitypayback.simulations.journeys.CaseAdminGroupSessionsJourneySimulation
```

Each journey has its own default load, about 5 minutes long: 1 user at once, a 90 second ramp, then a constant
rate for 200 seconds. The rates are sized so each journey puts about 4 requests a second on NDelius, the most dev
handled with no slowdown in the April 2026 runs. Journeys that make more NDelius calls start fewer users:

| Journey | NDelius calls per journey (approx.) | New users a second |
|---|---|---|
| SupervisorGroupSessionJourneySimulation | 13 | 0.33 |
| CaseAdminGroupSessionsJourneySimulation | 7 | 0.5 |
| CaseAdminIndividualPlacementJourneySimulation | 6 | 0.67 |
| CaseAdminOnlineLearningJourneySimulation | 6 | 0.67 |
| CaseAdminBulkUpdateGroupSessionJourneySimulation | 8 | 0.5 |
| CaseAdminCreateAppointmentJourneySimulation | 8 | 0.5 |
| CaseAdminAdjustHoursJourneySimulation | 9 | 0.4 |
| CaseAdminAppointmentFilesJourneySimulation | 15 | 0.25 |

`--load-multiplier` scales a journey's default load: `--load-multiplier 1.4` starts 40% more users in the same time
(about 5.6 NDelius requests a second instead of 4), and `--load-multiplier 0.5` halves it. Any of the `--nothing-for`,
`--at-once-users`, `--ramp-users`, `--ramp-users-during`, `--constant-users-per-sec` and
`--constant-users-per-sec-during` options sets that value directly, and wins over the multiplier. Each run also stops after
`--max-duration-seconds` (default: the load time plus 60 seconds), so a slowdown can't keep users piling up.

Delius in dev can only take a limited load. 2 new users a second on the supervisor journey (about 26 NDelius
requests a second) took dev down in December 2026, so step up from the defaults with care, and only while
the p95 response time stays low with no errors.

## User journeys

Each journey in `simulations/journeys` replays the API calls the UIs make for one of their E2E tests.
They exist to put load on each endpoint, not to cover every scenario: E2E tests that hit the same
endpoints (for example 'attended' and 'not attended' outcomes) share one journey.
`CommunityPaybackUserJourneysSimulation` runs them all together: each journey uses its default load divided by 8, so the
total NDelius load is about what one journey puts on it (about 4 requests a second). `LOAD_MULTIPLIER`, the other load
settings and the maximum duration apply to every journey. The journeys that update group session appointments each use
a different share of the sessions in the feeders, so they never update the same appointments.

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
adds a 60 minute travel time adjustment each iteration (about 116 hours over a default run, spread across the people in the
group session feeder), and appointment files deletes the file it uploads.

## Seed individual placements for load testing

In the Community Payback UI repository, run the **Seed unpaid work data** workflow with
`seed_data_file=load_test_individual_placements.yml` and `project=project-allocations`.
This creates four individual placement projects with 25 people each, each with a 200 hour
requirement. Project names are reused, but each run creates another 100 people and allocations.
The seeder uses the existing project allocation steps to schedule appointments in NDelius.

Once appointments are available, generate their Gatling feeder from this repository:

```shell
./tools/scripts/generate_loadtest_data.sh --project-type-group INDIVIDUAL
```

The generator finds projects named `Load test individual placement ...` in the CPB Automated Test Team,
fetches their appointments, and writes only `individual-placements-data.csv`. It uses the last seven
days by default; use `--from` and `--to` to choose another range. Appointments must have started before
they can be included, so run after 09:00 on the seeding day, or use an earlier appointment date.
Credentials are read from Kubernetes unless `--token` or client credentials are supplied.

The default GROUP generator mode leaves the individual feeder untouched. The group sessions, supervisor, bulk update,
adjust hours and appointment files journeys all use the same appointments (the supervisor feeder is a copy of the group
sessions one). Run alone they can still reuse an appointment when a feeder loops, but `CommunityPaybackUserJourneysSimulation`
gives each its own share of the sessions so they don't clash. Running several of the journeys' own simulations at the same time
does not, so run those separately to avoid concurrent writes to the same appointments.

## Recreate an E2E test

* start cp-stack
* clear existing logs
* run e2e tests in th ui package
* grab the logs in to a file (e2e.log)
* `grep "CommunityPaybackRequestLoggingFilter : Request data" e2e.log > e2e-request-data.log` > e2e-requests.log
* Use that new log to create a gatling feeder or modify an existing one.
