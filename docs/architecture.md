# Architecture

## Component flow

```mermaid
flowchart LR
  FI[Fault Injector] --> SIM[Simulator: Region A / B nodes]
  SIM -->|probe every 1s| MON[Monitor]
  MON -->|3 of last 5 failed| IM[Incident Manager]
  IM --> DB[(PostgreSQL)]
  RW[Recovery Worker] --> IM
  RW --> POL[Policy: pure decision]
  RW --> REM[Remediation Executor]
  REM --> IDEM[Idempotency Module]
  IDEM --> DB
  REM --> SIM
  RW -->|verify 3 probes| SIM
  EXP[Experiment Engine: virtual clock] --> POL
  EXP --> DB
  API[REST API] --> IM
  API --> EXP
  UI[React dashboard] --> API
```

## Why decision and execution are separate

`RecoveryPolicy.decide(PolicyContext)` is a pure function of counters, failure type, elapsed time and backup health.
It has no I/O, so it is unit-testable and the experiment engine can run the very same classes on a virtual clock.
`RemediationService` only executes; `RecoveryWorker` only orchestrates.

## Live recovery loop (one tick per second)

1. `DETECTED` -> `ANALYZING`.
2. `ANALYZING`: build `PolicyContext` (counts for the current epoch), ask the incident's policy, persist a `policy_runs`
   row (decision, reason, rejected alternatives). `ESCALATE` -> `ESCALATED`, `GIVE_UP` -> `FAILED`, otherwise create a
   `PENDING` action scheduled `delay` ms ahead and move to `REMEDIATING`.
3. `REMEDIATING`: when the action is due, mark `RUNNING`, execute through the idempotency module, then verify with
   3 consecutive healthy probes. Healthy -> `RECOVERED`; otherwise back to `ANALYZING` for another decision.

State lives in PostgreSQL, so after an application restart the next tick resumes. A persisted `RUNNING` action is
recovered by issuing a fresh fencing token before execution. The action retains its original idempotency key, allowing
the idempotency module to reconcile an already-applied effect instead of repeating it. This prevents an action holding
an outdated fencing token from remaining permanently blocked after a worker restart.

## Recovery safeguards

* Global cap of 8 actions per incident and a 240 s time budget (then `ESCALATE`).
* Failover is rejected when no healthy backup exists.
* Policies never loop: each has bounded retries and restarts.
* Operator re-open starts a new epoch, so counters reset deliberately and visibly.


## Fencing tokens and stale-worker protection

CloudRescue uses monotonically increasing fencing tokens to prevent outdated recovery executions from performing
database-coordinated remediation operations.

### Token allocation

* `service_fencing_tokens` stores the latest token for each service.
* Every new token allocation locks the service's token row using `PESSIMISTIC_WRITE`.
* The token is incremented and persisted before it is returned.
* Token allocation uses a `REQUIRES_NEW` transaction, so the new generation survives rollback of the recovery worker's transaction.
* Each `remediation_actions` row stores the token authorizing its execution.

### Execution validation

Before executing a remediation operation, `FencingService.executeWithToken()`:

1. Starts or joins the worker's database transaction.
2. Locks the corresponding service fencing-token row.
3. Compares the action's token with the service's current token.
4. Rejects execution with `StaleFencingTokenException` if the tokens differ.
5. Holds the database lock while the coordinated operation runs.

This serializes token allocation against an operation already holding the service's fencing lock.

### Worker restart and recovery

A newly created action receives a token before execution. A persisted action whose status is `RUNNING` receives a fresh token when resumed by the worker. This allows recovery to continue after a process interruption even if a newer token has already been allocated.

The logical action's idempotency key remains unchanged when its fencing token is renewed.

### Lost acknowledgements

If a simulated remediation effect succeeds but its acknowledgement is lost, the idempotency module reconciles the result on retry. Fencing authorization and idempotency serve different purposes: fencing rejects stale execution, while idempotency prevents duplicate logical effects.

### Scope and limitations

The current implementation provides database-coordinated fencing inside CloudRescue's simulated recovery environment. The database lock protects operations participating in the same transaction and database coordination model.

An independent downstream system, such as a real cloud provider or external service, must also validate fencing tokens at its own side-effect boundary to provide end-to-end distributed fencing. CloudRescue's current simulation does not establish that external enforcement.

## Data model

`service_nodes`, `fault_injections`, `incidents`, `incident_state_transitions`, `remediation_actions`,
`idempotency_records`, `policy_runs`, `experiment_runs`. Schema in `backend/src/main/resources/db/migration/V1__schema.sql`.
Timestamps are UTC (`TIMESTAMPTZ`); the dashboard shows UTC.

## Policies

| Policy | Behaviour |
|---|---|
| `FIXED_RETRY` | Retry every 3 s, up to 5 times, then give up. Baseline. |
| `EXPONENTIAL_BACKOFF` | Retry after 2/4/8/16 s, then restart up to twice, then give up. Never fails over. |
| `COST_AWARE` | Cheapest action likely to work for the observed failure type; immediate failover on suspected region outage. |
