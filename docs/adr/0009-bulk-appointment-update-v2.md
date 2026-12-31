# 0009 - Versioned bulk appointment update using the Delius bulk endpoint

Date: 2026-12-22

## Status

✅ Accepted

## Context

The v1 bulk appointment update endpoints (`PUT /supervisor/projects/{projectCode}/appointments/bulk` and `PUT /admin/projects/{projectCode}/appointments/bulk`) process each update independently through `AppointmentBulkUpdateService`. For every update the API fetches the appointment from Delius, validates it, calls Delius to update it, and publishes events. A request with N updates therefore makes at least 2N calls to Delius, in sequence, and each update is applied in its own Delius transaction.

Probation Integration (PI) has added a bulk endpoint, `PUT /projects/{projectCode}/appointments`, which takes many updates in a single request. The API client (`updateAppointments`) already exists. Its behaviour is:

- It returns an empty `200` and no body.
- It is all-or-nothing: the service is `@Transactional`, so a failure means nothing was applied.
- It reports only the first error: `400` for duplicate IDs or an appointment in another project, `404` for an unknown appointment or reference code, and `409` for a stale version. It does not say which update failed.

The existing contract (request and response shapes, per-update result types such as `SUCCESS`, `VERSION_CONFLICT`, `NOT_FOUND` and `SERVER_ERROR`) is used by clients and must be kept. Changing the behaviour of v1 in place would change the failure semantics for existing clients, so it needs to be a new version.

## Decision

Add new versioned endpoints that use the Delius bulk endpoint, and leave v1 untouched.

- `PUT /supervisor/v2/projects/{projectCode}/appointments/bulk` (`SUPERVISOR_USER`)
- `PUT /admin/v2/projects/{projectCode}/appointments/bulk` (`USER`)

Both keep the v1 request and response contract. `AppointmentBulkUpdateV2Service` is self-contained and does not use `AppointmentBulkUpdateService`.

### Processing

1. Reject duplicate appointment IDs in the request up front with a `400`, because Delius rejects them anyway.
2. For each update, fetch the appointment and run the same validation as a single update (`AppointmentUpdateService.prepareUpdate`). This produces either a final per-update result (validation failure, not found, or a no-op identical to the last update, which is `SUCCESS`) or a prepared update.
3. Compare the version of the fetched appointment with `deliusVersionToUpdate`. A mismatch is reported as `VERSION_CONFLICT` and the update is not sent, because Delius would otherwise reject the whole batch.
4. Send all remaining prepared updates to Delius in one bulk call (`AppointmentUpdateService.applyPreparedUpdates`), then publish the appointment events in the same transaction as v1 does for a single update.
5. Combine the results in the original request order.

```mermaid
sequenceDiagram
    participant C as Client
    participant API as Community Payback API
    participant D as Delius (PI)

    C->>API: PUT /v2/projects/{code}/appointments/bulk
    API->>API: Reject duplicate appointment IDs (400)
    loop each update
        API->>D: GET appointment
        D-->>API: appointment
        API->>API: Validate, skip no-ops, check version
    end
    API->>D: PUT /projects/{code}/appointments (one call)
    D-->>API: 200 (empty)
    API->>API: Publish appointment events
    API-->>C: Per-update results
```

```mermaid
flowchart TD
    A[Update in request] --> B{Appointment found?}
    B -- no --> N[NOT_FOUND]
    B -- yes --> V{Passes validation?}
    V -- no --> F[Validation result]
    V -- yes --> O{Identical to last update?}
    O -- yes --> S[SUCCESS, not sent]
    O -- no --> W{Version matches deliusVersionToUpdate?}
    W -- no --> VC[VERSION_CONFLICT, not sent]
    W -- yes --> R[Include in Delius bulk call]
```

### Failure handling

Delius applies the bulk call atomically, so a `4xx` rejection confirms that none of the sent updates were applied. This guarantee does not extend to `5xx` responses, timeouts or other transport failures: Delius may have committed every update before the response was lost, so the outcome is unknown.

| Delius response | Result for every sent update |
| --- | --- |
| `200` | `SUCCESS` |
| `409` | `VERSION_CONFLICT` |
| `404` | `NOT_FOUND` |
| other `4xx` | `SERVER_ERROR` |
| `5xx`, timeout or other exception | `SERVER_ERROR`, outcome unknown (logged to Sentry) |

For a `4xx` rejection the message states that none of the appointments in the request were updated. For other failures the message is the exception message and does not claim that nothing was applied; no events are published, so the API and Delius may disagree until the appointments are re-read, and clients should re-fetch before retrying. A rejection raises a `CommunityPaybackBulkUpdateRejected` telemetry event with `projectCode`, `upstreamStatus` and an `appointmentCount` metric, so we can see how often it happens. Updates that were already resolved before the call (validation failures, no-ops, stale versions) keep their own result.

The admin endpoint keeps the v1 behaviour of returning `400` or `500` when every update fails.

```mermaid
flowchart TD
    B[Delius bulk call] --> R{Response}
    R -- 200 --> S[SUCCESS for all sent updates + events]
    R -- 4xx --> J[Same failure result for all sent updates, telemetry, no events]
    R -- 5xx / timeout / error --> E[SERVER_ERROR for all sent updates, outcome unknown, Sentry, no events]
```

### Code structure

```mermaid
flowchart LR
    SC[SupervisorAppointmentsV2Controller] --> AS[AppointmentService.updateAppointmentsV2]
    AC[AdminAppointmentV2Controller] --> AS
    AS --> BV2[AppointmentBulkUpdateV2Service]
    BV2 --> UP[AppointmentUpdateService.prepareUpdate]
    BV2 --> UA[AppointmentUpdateService.applyPreparedUpdates]
    UA --> CL[Delius client updateAppointments]
    UA --> EV[Appointment events]
```

`AppointmentUpdateService` is split into `prepareUpdate` (validation of an already-fetched appointment, producing a `PreparedAppointmentUpdate`) and `applyPreparedUpdates` (the Delius call and event publishing). The existing single-update path is rebuilt on top of these two steps with no behaviour change.

### Delivery

The change is delivered as a stack of small pull requests:

1. Split `AppointmentUpdateService` into prepare and apply steps, with this ADR.
2. Add `AppointmentBulkUpdateV2Service` and `applyPreparedUpdates`.
3. Add the v2 supervisor and admin controllers, integration tests and OpenAPI coverage.
4. Add the stale-version pre-check and rejection telemetry.

## Consequences

- A request with N updates makes N reads and one write to Delius instead of N reads and N writes. Event publishing is unchanged.
- The bulk call is atomic, so a rejected (`4xx`) request leaves no partial updates in Delius. After a `5xx` or timeout the outcome is unknown, because Delius may have committed before the response was lost. Local events are only published after a confirmed successful call, so in that case Delius may hold updates that have no event; this is the same exposure as a lost response on a single update in v1.
- Because Delius does not identify the failing update, a `4xx` other than a stale version fails every sent update with the same result. The stale-version pre-check removes the most common cause, but a race with another writer between the read and the bulk call can still cause a `409` for the whole batch.
- We deliberately do not retry updates one by one after a rejection. That would make the failing path slower than v1 and could apply updates the client believed had failed.
- Clients migrate to v2 by changing the path. v1 stays available and unchanged until it is no longer used, at which point it and `AppointmentBulkUpdateService` can be removed.
- Credit from earlier updates in a batch is applied when validating later ones, so the remaining-time checks account for the batch. Automated travel-time adjustments are not included in those checks. The single-update path processes these adjustments explicitly after attendance commits, not through an appointment-update event listener; v2 must also arrange explicit post-commit travel-time processing. Including these adjustments in the remaining-time checks for later updates would mean coupling v2 validation to automated travel time, so that validation change is left out of scope.
- The reads are still sequential. They could be batched or fetched in parallel if latency from them becomes a problem.

### Possible follow-up

Ask PI to return a structured list of per-item errors, by validating every item before failing the batch. The API could then report the actual failing updates and exclude them, rather than failing every update in the batch. This is not required for v2 and is tracked through the rejection telemetry.
