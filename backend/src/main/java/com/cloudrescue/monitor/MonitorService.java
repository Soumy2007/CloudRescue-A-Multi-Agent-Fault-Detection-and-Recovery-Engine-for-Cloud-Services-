package com.cloudrescue.monitor;

import com.cloudrescue.fault.FaultService;
import com.cloudrescue.incident.Incident;
import com.cloudrescue.incident.RecoveryBudgetService;
import com.cloudrescue.incident.IncidentRepository;
import com.cloudrescue.incident.IncidentService;
import com.cloudrescue.incident.IncidentState;
import com.cloudrescue.observability.AvailabilityTracker;
import com.cloudrescue.observability.EventLog;
import com.cloudrescue.observability.RecoveryMetrics;
import com.cloudrescue.policy.FailureType;
import com.cloudrescue.policy.PolicyRegistry;
import com.cloudrescue.simulator.HealthResult;
import com.cloudrescue.simulator.ServiceNode;
import com.cloudrescue.simulator.ServiceNodeRepository;
import com.cloudrescue.simulator.SimulatorService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.List;
import java.util.Map;


/**
 * Polls every node, keeps a rolling probe history, and opens an incident when the active node of a service
 * fails at least 3 of its last 5 probes. A duplicate incident for an unresolved failure is prevented by an
 * application check and, as a backstop, by a partial unique index in PostgreSQL.
 */
@Service
public class MonitorService {
    private static final Logger log = LoggerFactory.getLogger(MonitorService.class);
    private static final int HISTORY = 60;
    private static final int DETECT_WINDOW = 5;
    private static final int DETECT_FAILURES = 3;

    private record Sample(boolean ok, int latencyMs, int status) {}

    private final ServiceNodeRepository nodes;
    private final SimulatorService simulator;
    private final IncidentService incidentService;
    private final IncidentRepository incidentRepo;
    private final FaultService faultService;
    private final PolicyRegistry policies;
    private final int probeTimeoutMs;
    private final boolean enabled;
    private final AvailabilityTracker availability;
    private final RecoveryMetrics metrics;
    private final long autoReopenMinAgeMs;
    private final int autoReopenMaxAttempts;

    private static final int HEALTHY_PROBES_TO_RESET = 5;

    private final Map<String, Integer> consecutiveHealthyProbes = new HashMap<>();
    private final Map<Long, Deque<Sample>> history = new HashMap<>();

private final RecoveryBudgetService recoveryBudgetService;

   public MonitorService(
        ServiceNodeRepository nodes,
        SimulatorService simulator,
        IncidentService incidentService,
        RecoveryBudgetService recoveryBudgetService,
        IncidentRepository incidentRepo,
        FaultService faultService,
        PolicyRegistry policies,
        AvailabilityTracker availability,
        RecoveryMetrics metrics,
        @Value("${cloudrescue.recovery.auto-reopen.min-age-ms:30000}") long autoReopenMinAgeMs,
        @Value("${cloudrescue.recovery.auto-reopen.max-attempts:3}") int autoReopenMaxAttempts,
        @Value("${cloudrescue.monitor.probe-timeout-ms:1000}") int probeTimeoutMs,
        @Value("${cloudrescue.workers.enabled:true}") boolean enabled) {
        this.nodes = nodes;
        this.simulator = simulator;
        this.incidentService = incidentService;
        this.recoveryBudgetService = recoveryBudgetService;
        this.incidentRepo = incidentRepo;
        this.faultService = faultService;
        this.policies = policies;
        this.probeTimeoutMs = probeTimeoutMs;
        this.enabled = enabled;
        this.availability = availability;
        this.metrics = metrics;
        this.autoReopenMinAgeMs = autoReopenMinAgeMs;

        if (autoReopenMaxAttempts < 1) {
    throw new IllegalArgumentException(
            "cloudrescue.recovery.auto-reopen.max-attempts must be at least 1"
    );
}
        this.autoReopenMaxAttempts = autoReopenMaxAttempts;
    }

    @Scheduled(fixedDelayString = "${cloudrescue.monitor.poll-interval-ms:1000}")
  public void poll() {
    if (!enabled) return;

    List<ServiceNode> all = nodes.findAll();
    List<String> servicesToResolve = new ArrayList<>();

synchronized (this) {
    for (ServiceNode n : all) {
        HealthResult r = simulator.probe(n, probeTimeoutMs);

        Deque<Sample> d = history.computeIfAbsent(
                n.id, k -> new ArrayDeque<>());

        d.addLast(new Sample(r.ok(), r.latencyMs(), r.status()));

        if (d.size() > HISTORY) {
            d.removeFirst();
        }

        if (n.active) {
            availability.record(n.serviceName, r.ok());

            if (r.ok()) {
               int healthyCount =
        consecutiveHealthyProbes.getOrDefault(n.serviceName, 0) + 1;

consecutiveHealthyProbes.put(n.serviceName, healthyCount);

                if (healthyCount >= HEALTHY_PROBES_TO_RESET) {
                    servicesToResolve.add(n.serviceName);
                }
            } else {
                consecutiveHealthyProbes.remove(n.serviceName);
            }
        }
    }
}

for (String serviceName : servicesToResolve) {
    try {
        int resolved = recoveryBudgetService.resolveEpisode(serviceName);

        synchronized (this) {
            consecutiveHealthyProbes.remove(serviceName);
        }

        if (resolved > 0) {
            log.info(
                "Recovery budget reset after {} consecutive healthy probes for {}",
                HEALTHY_PROBES_TO_RESET,
                serviceName
            );
        }
    } catch (RuntimeException e) {
        log.warn("Failed to reset recovery budget for {}. Will retry on next poll.",
                serviceName, e);
    }
}
        for (ServiceNode n : all) {
            if (!n.active) continue;
            int failures = failuresInWindow(n.id);
            if (failures < DETECT_FAILURES) continue;
            FailureType type = classify(n, all);
            if (incidentRepo.existsByServiceNameAndStateNot(n.serviceName, IncidentState.RECOVERED)) {
                // An unresolved incident exists. If it is a stale FAILED/ESCALATED one, the service has failed again
                // and nothing else would ever act on it, so give it another bounded recovery attempt.
                tryAutoReopen(n, type);
                continue;
            }
            try {
                Incident created = incidentService.open(n, type, policies.active().name(),
                        faultService.findActiveFaultId(n), "Detected " + type + " on " + n.serviceName + "@" + n.region);
                // open() has committed here, so this counts exactly one detected incident.
                metrics.incidentDetected(type);
                EventLog.info(log, "incident.detected", "incident_id", created.id, "service", n.serviceName,
                        "region", n.region, "failure_type", type, "policy", created.policyName,
                        "fault_id", created.faultInjectionId);
            } catch (DataIntegrityViolationException e) {
                log.debug("Incident for {} already open (unique index)", n.serviceName);
            }
        }
    }
   private void tryAutoReopen(ServiceNode n, FailureType type) {
    try {
        Long faultId = faultService.findActiveFaultId(n);

        recoveryBudgetService.tryReopen(
                n,
                type,
                policies.active().name(),
                faultId,
                autoReopenMaxAttempts,
                Duration.ofMillis(autoReopenMinAgeMs)
        ).ifPresent(result -> {
            Incident reopened = result.incident();

            EventLog.info(log, "incident.auto_reopened",
                    "incident_id", reopened.id,
                    "service", n.serviceName,
                    "region", n.region,
                    "failure_type", type,
                    "policy", reopened.policyName,
                    "epoch", reopened.epoch,
                    "attempt_for_this_failure", result.attempt(),
                    "max_attempts", autoReopenMaxAttempts);
        });

    } catch (RuntimeException e) {
        log.debug("Auto re-open skipped for {}: {}", n.serviceName, e.toString());
    }
}

    private synchronized int failuresInWindow(Long nodeId) {
        Deque<Sample> d = history.get(nodeId);
        if (d == null) return 0;
        List<Sample> list = new ArrayList<>(d);
        int from = Math.max(0, list.size() - DETECT_WINDOW);
        return (int) list.subList(from, list.size()).stream().filter(s -> !s.ok()).count();
    }

    /** Heuristic: several nodes in the same region failing together suggests a regional problem. */
    private FailureType classify(ServiceNode n, List<ServiceNode> all) {
        boolean peersFailing = all.stream().anyMatch(o -> !o.id.equals(n.id) && o.region.equals(n.region)
                && failuresInWindow(o.id) >= DETECT_FAILURES);
        if (peersFailing) return FailureType.REGION_SUSPECTED;
        Sample last = lastSample(n.id);
        if (last == null || last.status() == 503) return FailureType.UNAVAILABLE;
        return last.status() == 504 ? FailureType.HIGH_LATENCY : FailureType.HIGH_ERROR_RATE;
    }

    private synchronized Sample lastSample(Long nodeId) {
        Deque<Sample> d = history.get(nodeId);
        return d == null || d.isEmpty() ? null : d.peekLast();
    }

    /** After a verified recovery the old failures must not trigger a fresh incident. */
    public synchronized void clearHistory(String serviceName) {
        nodes.findByServiceName(serviceName).forEach(n -> history.remove(n.id));
    }

    public boolean isBackupHealthy(String serviceName) {
        return nodes.findFirstByServiceNameAndActiveFalse(serviceName).map(b -> {
            Sample s = lastSample(b.id);
            return s != null ? s.ok() : simulator.probe(b, probeTimeoutMs).ok();
        }).orElse(false);
    }

    public synchronized List<NodeHealth> snapshot() {
        List<NodeHealth> out = new ArrayList<>();
        for (ServiceNode n : nodes.findAll()) {
            Deque<Sample> d = history.getOrDefault(n.id, new ArrayDeque<>());
            List<Sample> list = new ArrayList<>(d);
            Sample last = list.isEmpty() ? null : list.get(list.size() - 1);
            Double avail = list.isEmpty() ? null : 100.0 * list.stream().filter(Sample::ok).count() / list.size();
            List<Boolean> recent = list.subList(Math.max(0, list.size() - 30), list.size()).stream().map(Sample::ok).toList();
            out.add(new NodeHealth(n.id, n.serviceName, n.region, n.role.name(), n.active,
                    last == null ? null : last.ok(), last == null ? null : last.latencyMs(),
                    last == null ? null : last.status(), avail, recent));
        }
        return out;
    }
}
