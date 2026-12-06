# Stale Incident Auto-Reopen

## 1. The Problem This Fixes

CloudRescue allows only one unresolved incident per service through a partial unique index in PostgreSQL.

`FAILED` and `ESCALATED` incidents count as unresolved. Previously, an old failed incident could block detection of every later failure of that service. The monitor detected the new failure, but could not create a new incident or automatically recover the service until an operator manually reopened the old incident.

## 2. Automatic Reopen Rule

When the monitor detects that the node serving a service has failed at least 3 of its last 5 health probes, and the blocking incident is `FAILED` or `ESCALATED`, CloudRescue attempts to reopen the existing incident.

Both conditions must be satisfied:

| Limit | Default | Configuration |
|---|---|---|
| Minimum time the incident must remain in its final state | 30 seconds | `cloudrescue.recovery.auto-reopen.min-age-ms` (`AUTO_REOPEN_MIN_AGE_MS`) |
| Maximum automatic reopen attempts per failure episode | 3 | `cloudrescue.recovery.auto-reopen.max-attempts` (`AUTO_REOPEN_MAX_ATTEMPTS`) |

## 3. Persistent Recovery Attempt Budget

The recovery-attempt budget belongs to a failure episode, not to an individual incident.

CloudRescue stores failure episodes in PostgreSQL using the `recovery_failure_episodes` table.

Each episode maintains:

- Service name
- Associated fault injection ID, when available
- Number of attempts already used
- Maximum allowed attempts
- Episode start time
- Active or resolved status
- Resolution timestamp

The database enforces at most one active failure episode per service through a partial unique index.

### Attempt reservation

Before reopening an incident, CloudRescue reserves an attempt using an atomic database update.

This prevents concurrent recovery operations from exceeding the configured attempt limit.

When the attempt budget is exhausted, further automatic reopen attempts are rejected for that failure episode.

### Reset after healthy probes

The monitor tracks consecutive successful health probes for the active node serving each service.

After 5 consecutive healthy probes:

1. The monitor attempts to resolve the active failure episode in PostgreSQL.
2. The healthy-probe counter is cleared after the database operation succeeds.
3. A reset event is logged only when an active episode was actually resolved.
4. If the database operation fails, the counter is retained so the monitor can retry on a subsequent poll.

A failed health probe resets the consecutive healthy-probe counter.

**Persistence distinction:**
- Recovery failure episodes and their attempt budgets persist in PostgreSQL across backend restarts.
- The consecutive healthy-probe counter is maintained in memory and starts again after a backend restart.

A later, separate failure after the previous episode has been resolved receives a fresh attempt budget.

## 4. What Happens When an Incident Is Reopened?

When an eligible incident is reopened:

- Its epoch is incremented, allowing policy action counters to start again.
- It adopts the policy currently selected in the dashboard.
- Its failure type is updated to reflect the newly detected failure.
- Its fault injection ID is updated when available.
- Its state transitions from `FAILED` or `ESCALATED` to `ANALYZING`.

The following events are logged:

- `incident.transition`
- `incident.auto_reopened`

The automatic reopen event includes the attempt number and maximum allowed attempts.

Reopening an incident does not mark it as recovered.

## 5. What Does Not Change?

- Recovery still requires a successful remediation action and verification of the expected post-state, as implemented in Phase 2.
- Reopening never directly marks an incident as `RECOVERED`.
- Incidents in `DETECTED`, `ANALYZING`, or `REMEDIATING` states are not automatically reopened.
- A healthy service keeps its old `FAILED` incident. It is reopened only when another failure is detected.
- Manual operator reopening from the dashboard is not restricted by the automatic recovery-attempt budget.

## 6. Why a Reopened Incident Can Still Fail to Recover

The reopened incident adopts the policy currently selected in the dashboard.

For example, `FIXED_RETRY` only performs retry actions. It cannot repair a crashed node by itself.

For crash scenarios, `COST_AWARE` can select retry, restart, and failover strategies.

However:

- Restart can fail if the region is unavailable.
- Restart can fail while a restart-failure fault is active.
- Failover can be rejected if the backup node is unhealthy.

The recovery engine must still verify the expected service state before declaring recovery successful.

## 7. Known Limitations

- Once the automatic attempt budget is exhausted, an unrepairable service remains `FAILED` until an operator intervenes or the failure episode is resolved and a later failure creates a new episode.
- A stale `FAILED` incident whose service is healthy still remains unresolved. Automatic closure of such incidents is not implemented.
- The default 30-second minimum age can delay automatic reopening after a new failure.
- Consecutive healthy-probe tracking is in memory, although the recovery-attempt budget is persistent.
- Recovery metrics and availability tracking have separate persistence characteristics; this document describes only the automatic reopen budget.

## 8. Configuration

The following environment variables control automatic reopening:

| Environment variable | Default | Purpose |
|---|---:|---|
| `AUTO_REOPEN_MIN_AGE_MS` | `30000` | Minimum age of a failed incident before automatic reopening |
| `AUTO_REOPEN_MAX_ATTEMPTS` | `3` | Maximum automatic reopen attempts per failure episode |

The persistent recovery-budget schema is introduced by:

`V4__persistent_recovery_budget.sql`
