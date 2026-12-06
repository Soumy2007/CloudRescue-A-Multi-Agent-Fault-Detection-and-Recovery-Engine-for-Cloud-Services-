# CloudRescue

**Failure-aware cloud workload recovery manager.** CloudRescue watches simulated cloud services in two logical
regions, detects failures, opens incidents, picks a recovery strategy (retry, restart, or failover), executes it
safely with idempotency, verifies recovery, and measures which policy works best.

> **The cloud is simulated.** Services, regions and failures are controlled in-process. Detection, the incident
> state machine, policy logic, idempotency, PostgreSQL persistence and the experiment analytics are real code.
> Nothing here performs real multi-region failover.

## Run locally with Docker Compose

From the repository root, create a local configuration on first setup. In Windows CMD:

```cmd
if not exist .env copy .env.example .env
```

Set your local database and bootstrap login settings and a private JWT signing secret in `.env`. Keep this file private. To start the application and monitoring together:

```sh
docker compose -f docker-compose.yml -f docker-compose.monitoring.yml up --build -d
```

| Service | Address on the demonstrated setup |
| --- | --- |
| Dashboard | http://localhost:5173 |
| Backend health | http://localhost:8081/actuator/health |
| Swagger UI | http://localhost:8081/swagger-ui.html |
| Prometheus | http://localhost:9090 |
| Grafana | http://localhost:3001 |

Sign in with your configured CloudRescue account. ADMIN can inject faults and reset them. VIEWER can inspect services. Protected API reads such as `GET /api/services` require a valid bearer token. Grafana uses its own login.

To stop the stack while retaining named volumes:

```sh
docker compose -f docker-compose.yml -f docker-compose.monitoring.yml down
```

## Guided demo

1. **Overview tab.** Six nodes appear: `payment`, `order`, `auth` in Region A (serving) and Region B (standby).
   Each row has a heartbeat strip of the last 30 probes.
2. **Crash.** Inject `CRASH` on `payment-service @ A`. About 3 seconds later an incident opens. Watch the strip go red,
   then the policy retries once, restarts the service, verifies health, and the incident reaches `RECOVERED`.
3. **Region outage.** Click *Reset all faults*, then inject `REGION_OUTAGE` on region A. All three services fail
   together, are classified `REGION_SUSPECTED`, and the `COST_AWARE` policy fails them over to Region B.
   In **Traffic**, simulate a payment request before the outage, while B is serving, and after expiry when A resumes serving. Compare the region, node ID and status in the history.
4. **Compare policies live.** Switch the policy dropdown to `FIXED_RETRY`, inject a `CRASH`, and watch it retry
   five times and end `FAILED`. Open the incident and press *Re-open & restart* (operator path).
5. **Lost acknowledgement.** Inject `ACK_LOSS` (severity 1.0) and then `CRASH` on one node. The restart happens,
   its acknowledgement is "lost", and the retry is *reconciled* instead of restarting twice. See "replayed stored
   result" on the action row and `duplicateEffects = 0`.
6. **Experiments tab.** Run the experiment: 6 scenarios x 3 policies x 30 trials on a virtual clock in about a second.

## Architecture (modular monolith)

```text
Fault Injector -> Simulator (Region A / B nodes)
                       | probes
                 Monitor -- 3 of last 5 probes failed --> Incident Manager (state machine, PostgreSQL)
                                                                 |
                                         Recovery Worker --> Policy (decides) --> Remediation Executor (acts)
                                                                                    |  via Idempotency module
                                                                                    v
                                                          verify (3 probes) --> RECOVERED / re-analyze / FAILED / ESCALATED
Experiment Runner (virtual clock, same policies) --> Analytics --> REST API --> React dashboard
```

| Package | Responsibility |
| --- | --- |
| `simulator` | In-memory nodes, health probes, restart, effect log |
| `fault` | Fault injection records, expiry, reset, dev/test gate |
| `monitor` | Polling, rolling window detection, failure classification |
| `incident` | Incident entity, validated state machine, transition audit, optimistic locking |
| `policy` | `RecoveryPolicy` interface, 3 policies, decision audit. Pure logic, no I/O |
| `remediation` | Executor (retry/restart/failover) and the recovery worker loop |
| `idempotency` | Durable keys, request hash, concurrency claim, reconciliation |
| `experiment` | Deterministic simulation engine and trial persistence |
| `analytics` | Means, sample standard deviations, live stats, metric definitions |
| `auth` | Login, JWT authentication and role-based access |
| `traffic` | Simulated traffic and request history |
| `api` | Thin controllers, DTOs, consistent errors |

More detail: [docs/architecture.md](docs/architecture.md), [docs/api.md](docs/api.md),
[docs/experiment-methodology.md](docs/experiment-methodology.md), [docs/recovery-rules.md](docs/recovery-rules.md).

## Incident state machine

```text
DETECTED -> ANALYZING -> REMEDIATING -> RECOVERED
              |  ^           |  |
              |  +-----------+  +--> FAILED  --(operator re-open)--> ANALYZING
              +--> ESCALATED --(operator re-open)--> ANALYZING
              +--> FAILED   (policy gives up before scheduling anything)
```

Invalid transitions throw `InvalidTransitionException` (HTTP 409). Each transition and its audit row commit in one transaction. `@Version` optimistic locking prevents conflicting updates. Each recovery step also runs in one transaction that first takes a pessimistic row lock on the incident (`SELECT ... FOR UPDATE`), so two workers cannot step the same incident at the same time.

A partial unique index (`uq_one_unresolved_incident_per_service`) blocks duplicate incidents at the database level.

## Idempotency (and its honest limits)

A unique key alone does **not** give exactly-once execution. If the acknowledgement is lost after the effect happened,
the caller cannot tell. CloudRescue handles this by:

1. Claiming the key atomically (`INSERT ... ON CONFLICT DO NOTHING`).
2. Replaying the stored result for repeats; rejecting the same key with a different request hash (409).
3. Marking ambiguous runs `UNKNOWN` and **reconciling** against the downstream effect log before ever executing again.
4. Taking over `UNKNOWN`/stale claims with a compare-and-set so only one re-executor wins.

Retried remediation actions reuse the same key (`inc-<incidentId>-act-<seq>`).

## Tests

Run from the project root in Bash with Java 21, Maven, Node/npm and Docker available. Testcontainers starts PostgreSQL for integration tests.

```bash
(cd backend && mvn -B clean verify)
(cd frontend && npm ci && npm run build)
```

* Unit: policies, state machine, simulation engine (determinism, detection delay, idempotency effect).
* Integration (Testcontainers + PostgreSQL): idempotency under 8 concurrent threads, hash-mismatch rejection,
  ambiguous-outcome reconciliation, valid/invalid transitions, concurrent conflicting transitions, duplicate-incident
  prevention, re-open rules, and end-to-end crash / region-outage / lost-ack recovery.

## Verification status

Local demonstration, 6 December 2026:

- **Backend:** 110 tests passed with zero failures, errors or skips, including PostgreSQL integration tests.
- **Access control:** health returned HTTP 200. An anonymous request to the services API returned HTTP 401. The security suite includes a VIEWER denied an admin operation (403).
- **Traffic:** 28 of 28 sampled payment requests succeeded, with 30.7 ms average simulated latency. Requests 1–16 used A, 17–21 used B during the regional outage, and 22–28 returned to A. Manual samples demonstrate routing changes; they do not measure continuous uptime.
- **Monitoring:** Prometheus reported the backend scrape target UP. Grafana displayed the CloudRescue Recovery dashboard with live metrics.
- **Policy experiment:** six scenarios × three policies × 30 trials, seed 1000. Fixed retry recovered 47/180, exponential backoff 115/180 and cost-aware 180/180. Cost-aware incurred the highest mean model cost (3.58 units).
- **CI:** the workflow runs backend verification and frontend builds on pushes and pull requests, followed by base Compose configuration validation. The evidence above comes from local runs.

## Limitations

* Simulated regions, services and failures; no real traffic switching.
* Single application instance. Multi-instance safety relies on optimistic locking, the unique action sequence and the
  idempotency claim, but it has not been load- or chaos-tested.
* Failure classification (region vs service) is a heuristic over probe results.
* Overlapping faults on the same node follow last-writer-wins in the simulator.
* A crashed standby node is not repaired automatically (no incident is opened for it) and blocks failover for that service.
* Experiment cost values are assumptions. Experiment duplicates use an in-memory model of idempotency; the real
  database-backed implementation is covered by the integration tests instead.
* Fault injection is gated by `FAULT_INJECTION_ENABLED`. Administrative API operations also require the ADMIN role. This stack is intended for local demonstration.

## Ideas for extensions (not built)

Rolling-window anomaly detection (z-score), a human-approved LLM incident summary, RabbitMQ between components, Prometheus alerting rules and Alertmanager, distributed tracing, Resilience4j circuit breakers, server-sent events for the dashboard.

## Observability and monitoring

CloudRescue exposes Prometheus metrics, structured logs, and an **Observability** dashboard tab. All measurements describe the
**simulated** services and regions, not real infrastructure.

Prometheus scrapes `/actuator/prometheus`. The authenticated dashboard calls `/api/observability/summary`. In Grafana, open **CloudRescue → CloudRescue Recovery** to inspect incident counts, failover attempts, verification outcomes and recovery duration. The monitoring Compose command appears in the setup section above.

Metric definitions, log events, PromQL examples, failure behavior and limitations are in
[docs/observability.md](docs/observability.md); the design is in [docs/observability-plan.md](docs/observability-plan.md).
Actuator endpoints have no authentication: do not expose the backend port to untrusted networks.
