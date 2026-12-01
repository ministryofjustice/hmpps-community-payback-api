# 0008 - Serialise course completion resolutions with PostgreSQL row locks

Date: 2026-11-30

## Status

✅ Accepted

## Context

Course completion resolutions can create or update an appointment in Delius before the API commits its local database transaction. More than one request can resolve the same completion, including requests with different credit amounts or idempotency keys. A client timeout does not necessarily stop the original request from processing.

An incident on 2026-11-27 demonstrated the following race:

1. A request reads an unresolved completion, passes validation and waits on a slow downstream call.
2. Another request records a resolution for that completion.
3. The original request resumes and creates an appointment in Delius.
4. Its local resolution insert fails because the unique constraint permits only one resolution per completion.
5. The local transaction rolls back, but the external appointment creation is not part of that transaction.

The unique constraint protects the local resolution table, but detects the conflict after the external side effect. Checking for an existing resolution without locking also leaves a gap between the check and the appointment creation.

[ADR 0004](0004-idempotent-apis.md) describes request idempotency. The current Redis filter coordinates requests by a hash of the idempotency key and request body, when the header is supplied. It does not identify all requests concerning the same completion, and its two-second lock lease can expire during a slow request. Course completion processing needs protection based on the completion's identity, independently of request headers and payloads.

## Decision

Acquire a PostgreSQL row lock on the parent course completion before reading its resolution or performing resolution validation and downstream appointment changes. Hold that lock until the resolution transaction commits or rolls back.

`EteCourseCompletionEventEntityRepository.findIdForUpdate` executes:

```sql
SELECT id
FROM ete_course_completion_events
WHERE id = :id
FOR UPDATE;
```

The parameter is the course completion UUID. Lock the parent because it exists even when no resolution has been recorded; there is no child resolution row to lock in that case.

Within `EteService.recordCourseCompletionResolution`, the sequence is:

1. Begin the existing Spring `@Transactional` operation, set a transaction-scoped lock wait limit and acquire the parent row lock.
2. Load the completion and its resolution in a separate query after acquiring the lock.
3. Apply the existing resolution validation. For credit-time submissions, an identical saved resolution returns successfully without changing an appointment; a different saved resolution is rejected.
4. For an unresolved completion, create or update the appointment and save the resolution.
5. Commit or roll back the transaction, releasing its row lock.

The separate read matters when a request waits for another transaction to commit. Under PostgreSQL's default `READ COMMITTED` isolation, the subsequent query can see the resolution committed while the locking query was waiting. The resolution transaction must acquire the lock before loading the entity, rather than reuse resolution state loaded earlier in that transaction.

Use an explicit native query returning only the UUID to lock the parent without fetching its relationships. This keeps lock acquisition separate from loading the eager PDU and optional resolution. Do not add JPA `@Lock` to this native query: the SQL already specifies the lock. An entity-returning JPQL query with `@Lock(PESSIMISTIC_WRITE)` would be an alternative requiring verification of its generated queries and relationship loading.

`recordCourseCompletionResolution` must be the outermost transaction. If a caller has already loaded the completion in the same persistence context, the load after acquiring the lock returns that cached copy and would not see a resolution committed while waiting.

### Lock wait limit

Before locking, the transaction runs:

```sql
SELECT set_config('lock_timeout', :timeout, true);
```

The `true` argument scopes the setting to the current transaction. The limit is configured by `database.lock-timeout` (environment variable `DATABASE_LOCK_TIMEOUT`, default `30s`) and must be positive, because PostgreSQL treats zero as no limit. It applies only to transactions that set it; other database access is unaffected.

If the lock is not acquired within the limit, PostgreSQL cancels the locking statement and the API returns HTTP 409 Conflict, asking the client to try again. A retry after the lock holder commits sees its resolution and receives the usual 204 or 400, so a timeout never causes a duplicate.
All code paths that resolve a completion must follow this locking sequence. Keep the unique resolution constraint as a database backstop. No schema change is required.

## Alternatives considered

| Alternative | Reason for not choosing it for this flow |
| --- | --- |
| Unique constraint or optimistic version check alone | A conflict detected during persistence can occur after the external appointment has already been created. |
| Kotlin `Mutex`, Java `synchronized` or `ReentrantLock` | These coordinate execution within one API instance and do not protect requests handled by different pods. |
| Redis lock keyed by completion UUID | Viable, but requires ownership handling, lease renewal and safe behaviour when renewal fails. It must cover the database commit, not just the service method body. The database already coordinates the relevant transaction. |
| Persist a processing claim and perform downstream work outside a long transaction | Could reduce transaction duration, but requires recovery of abandoned claims and repeat-safe external processing. This is a larger workflow change. |

## Consequences

### Consistent processing across API instances

PostgreSQL coordinates the lock across all API pods. Requests for the same completion wait for the preceding transaction to finish. For credit-time submissions, identical requests return HTTP 204 without another appointment change; conflicting requests return HTTP 400 through the existing validation. Different completion rows can be processed concurrently, and ordinary non-locking reads can continue. Locking does not redefine validation for other resolution types.

This supplements the idempotency filter rather than replacing it. The filter can still coordinate and cache successful responses for repeated requests, while the row lock protects the completion across different request keys and bodies. This change does not modify the Redis lock lease or caching behaviour.

### Transaction duration and failure handling

The row lock remains held during downstream calls. Slow Delius responses therefore increase transaction duration, and waiting requests occupy database connections for up to the lock wait limit. Connection-pool pressure needs consideration as usage grows.

Commit or rollback releases the lock automatically. If an API process dies, PostgreSQL releases its locks when it detects that the database session has ended. A UI timeout alone does not end the backend transaction. A hung process with an open database connection can retain the lock until the transaction or session is ended.

The lock wait limit bounds waiters only; it does not terminate the transaction holding the lock. This change introduces no transaction or idle-transaction timeout. Monitoring and an appropriately chosen idle-transaction timeout remain separate operational hardening options.

### External effects still require recovery

The lock does not make the PostgreSQL transaction and Delius HTTP calls atomic. A crash or persistence failure after a successful Delius call can still leave an external change without a committed local record. External references, compensation and recovery remain separate concerns covered by [ADR 0005](0005-avoiding-orphaned-ndelius-entities.md). This decision prevents overlapping resolution processing; it does not replace those mechanisms or remove existing orphaned appointments.

## Validation

`CourseCompletionResolutionConcurrencyIT` contains separate tests for identical and differing submissions. The test uses a real PostgreSQL transaction to hold the completion row lock while coroutines issue two HTTP requests. It then:

1. Polls PostgreSQL until both request sessions are blocked behind the test transaction, including indirect waiters in the lock queue. The query is scoped to the test connection's backend PID, which is distinct from the completion UUID.
2. Verifies that no Delius appointment creation has occurred while both requests are blocked.
3. Commits the test transaction, allowing the requests to acquire the production lock in either order.
4. Verifies the expected HTTP responses, one external create call, one local appointment and one saved resolution matching the successful request.

The test transaction is rolled back on failure and its connection is returned to the pool. Polling and HTTP waits are bounded. External Delius calls use WireMock; application services and appointment ID generation are not mocked.

The zero-creation assertion distinguishes this from merely starting two coroutines together, which could execute sequentially and miss the race. As a negative control, temporarily removing the production lock caused the differing-submission test to detect two create calls while it expected zero. Restoring the lock made both tests pass.

## Implementation

- [Locking repository query](../../src/main/kotlin/uk/gov/justice/digital/hmpps/communitypaybackapi/entity/EteCourseCompletionEventEntityRepository.kt)
- [Resolution transaction](../../src/main/kotlin/uk/gov/justice/digital/hmpps/communitypaybackapi/service/EteService.kt)
- [Concurrency integration tests](../../src/test/kotlin/uk/gov/justice/digital/hmpps/communitypaybackapi/integration/CourseCompletionResolutionConcurrencyIT.kt)
