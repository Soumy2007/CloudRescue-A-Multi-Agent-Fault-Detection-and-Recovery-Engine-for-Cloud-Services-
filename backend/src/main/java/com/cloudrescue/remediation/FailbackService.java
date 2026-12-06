
package com.cloudrescue.remediation;

import com.cloudrescue.incident.IncidentRepository;
import com.cloudrescue.incident.IncidentState;
import com.cloudrescue.simulator.HealthResult;
import com.cloudrescue.simulator.ServiceNode;
import com.cloudrescue.simulator.ServiceNodeRepository;
import com.cloudrescue.simulator.SimulatorService;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.List;
@Service
public class FailbackService {

    private static final Logger log =
            LoggerFactory.getLogger(FailbackService.class);
    private static final List<IncidentState> ACTIVE_RECOVERY_STATES =
        List.of(
                IncidentState.DETECTED,
                IncidentState.ANALYZING,
                IncidentState.REMEDIATING
        );
    private final ServiceNodeRepository nodes;
    private final SimulatorService simulator;
    private final FencingService fencing;
    private final IncidentRepository incidents;

    private final Map<String, Integer> healthyProbes =
            new ConcurrentHashMap<>();

    private final int probeTimeoutMs;
    private final int requiredHealthyProbes;
    private final boolean enabled;

    public FailbackService(
            ServiceNodeRepository nodes,
            SimulatorService simulator,
            FencingService fencing,
            IncidentRepository incidents,
            @Value("${cloudrescue.monitor.probe-timeout-ms:1000}")
            int probeTimeoutMs,
            @Value("${cloudrescue.failback.required-healthy-probes:5}")
            int requiredHealthyProbes,
            @Value("${cloudrescue.failback.enabled:true}")
            boolean enabled) {

        this.nodes = nodes;
        this.simulator = simulator;
        this.fencing = fencing;
        this.incidents = incidents;
        this.probeTimeoutMs = probeTimeoutMs;
        this.requiredHealthyProbes = requiredHealthyProbes;
        this.enabled = enabled;

        if (requiredHealthyProbes < 1) {
            throw new IllegalArgumentException(
                    "Failback healthy probes must be at least 1");
        }
    }

    @Scheduled(fixedDelayString =
            "${cloudrescue.failback.check-interval-ms:1000}")
    public void checkForFailback() {

        if (!enabled) {
            return;
        }

        nodes.findAll().stream()
                .map(node -> node.serviceName)
                .distinct()
                .forEach(this::checkService);
    }

    private void checkService(String serviceName) {

        var serviceNodes = nodes.findByServiceName(serviceName);

        ServiceNode primary = serviceNodes.stream()
                .filter(n -> "A".equals(n.region))
                .filter(n -> n.role.name().equals("PRIMARY"))
                .findFirst()
                .orElse(null);

        ServiceNode backup = serviceNodes.stream()
                .filter(n -> "B".equals(n.region))
                .filter(n -> n.role.name().equals("BACKUP"))
                .findFirst()
                .orElse(null);

        if (primary == null || backup == null) {
            healthyProbes.remove(serviceName);
            return;
        }

        // Failback is needed only when Region B is serving.
        if (!backup.active || primary.active) {
            healthyProbes.remove(serviceName);
            return;
        }

        // Never interfere with an unresolved recovery incident.
        if (incidents.existsByServiceNameAndStateIn(
        serviceName, ACTIVE_RECOVERY_STATES)) {
        healthyProbes.remove(serviceName);
    return;
}

        HealthResult health =
                simulator.probe(primary, probeTimeoutMs);

        if (!health.ok()) {
            healthyProbes.remove(serviceName);
            return;
        }

        int count = healthyProbes.merge(
                serviceName, 1, Integer::sum);

        if (count < requiredHealthyProbes) {
            return;
        }

        healthyProbes.remove(serviceName);

        performFailback(serviceName);
    }

    private void performFailback(String serviceName) {

        try {
            // Obtain a fresh fencing token before changing node roles.
            long token = fencing.issueToken(serviceName);

            Boolean switched = fencing.executeWithToken(
                    serviceName,
                    token,
                    () -> {
            if (incidents.existsByServiceNameAndStateIn(
                   serviceName, ACTIVE_RECOVERY_STATES)) {
              return false;
          }
                        ServiceNode primary = nodes
                                .findByServiceName(serviceName)
                                .stream()
                                .filter(n -> "A".equals(n.region))
                                .filter(n -> n.role.name().equals("PRIMARY"))
                                .findFirst()
                                .orElseThrow();

                        ServiceNode backup = nodes
                                .findByServiceName(serviceName)
                                .stream()
                                .filter(n -> "B".equals(n.region))
                                .filter(n -> n.role.name().equals("BACKUP"))
                                .findFirst()
                                .orElseThrow();

                        // Recheck current state inside the fenced transaction.
                        if (primary.active || !backup.active) {
                            return false;
                        }

                        // Recheck Region A immediately before switching.
                        if (!simulator.probe(
                                primary, probeTimeoutMs).ok()) {
                            return false;
                        }

                        // Deactivate backup first.
                        backup.active = false;
                        nodes.saveAndFlush(backup);

                        // Activate original primary.
                        primary.active = true;
                        nodes.saveAndFlush(primary);

                        // Verify the new active node before committing.
                        if (!simulator.probe(
                                primary, probeTimeoutMs).ok()) {

                            primary.active = false;
                            nodes.saveAndFlush(primary);

                            backup.active = true;
                            nodes.saveAndFlush(backup);

                            return false;
                        }

                        return true;
                    });

            if (Boolean.TRUE.equals(switched)) {
                log.info(
                        "FAILBACK SUCCESS: {} traffic moved from Region B to Region A",
                        serviceName);
            } else {
                log.info(
                        "FAILBACK SKIPPED: {} node state changed or Region A is unhealthy",
                        serviceName);
            }

        } catch (RuntimeException e) {
            log.error(
                    "FAILBACK ERROR for {}: {}",
                    serviceName, e.getMessage(), e);
        }
    }
}
