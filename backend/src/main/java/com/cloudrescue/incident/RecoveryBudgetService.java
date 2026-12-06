
package com.cloudrescue.incident;

import com.cloudrescue.policy.FailureType;
import com.cloudrescue.simulator.ServiceNode;

import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Duration;
import java.util.Optional;

@Service
public class RecoveryBudgetService {

    public record ReopenResult(Incident incident, int attempt) {}

    private static class ReopenNotEligibleException extends RuntimeException {
        ReopenNotEligibleException() {
            super("Incident is no longer eligible for automatic reopening");
        }
    }

    private final RecoveryFailureEpisodeRepository episodes;
    private final IncidentRepository incidents;
    private final IncidentService incidentService;
    private final Clock clock;

    public RecoveryBudgetService(
            RecoveryFailureEpisodeRepository episodes,
            IncidentRepository incidents,
            IncidentService incidentService,
            Clock clock) {
        this.episodes = episodes;
        this.incidents = incidents;
        this.incidentService = incidentService;
        this.clock = clock;
    }

    @Transactional
    public Optional<ReopenResult> tryReopen(
            ServiceNode node,
            FailureType failureType,
            String policyName,
            Long faultInjectionId,
            int maxAttempts,
            Duration minAge) {

        episodes.createActiveEpisodeIfAbsent(
                node.serviceName,
                faultInjectionId,
                maxAttempts,
                clock.instant());

        episodes.updateActiveEpisodeFault(
                node.serviceName,
                faultInjectionId);

        RecoveryFailureEpisode episode =
                episodes.findFirstByServiceNameAndActiveTrue(node.serviceName)
                        .orElseThrow(() ->
                                new IllegalStateException("Active recovery episode not found"));

        Optional<Integer> reservedAttempt =
        episodes.reserveAttempt(episode.id);

if (reservedAttempt.isEmpty()) {
    return Optional.empty();
}

int attempt = reservedAttempt.get();

        // Serialize concurrent attempts against the same incident.
                Incident blocking = incidents.findBlockingIncidentsForUpdate(
                        node.serviceName,
                        IncidentState.RECOVERED,
                        PageRequest.of(0, 1)
                ).stream()
                        .findFirst()
                        .orElseThrow(ReopenNotEligibleException::new);

        Incident reopened = incidentService.reopenIfStale(
                blocking.id,
                policyName,
                failureType,
                faultInjectionId,
                minAge
        ).orElseThrow(ReopenNotEligibleException::new);

        return Optional.of(new ReopenResult(reopened, attempt));
    }
@Transactional
public int resolveEpisode(String serviceName) {
    return episodes.resolveActiveEpisode(serviceName, clock.instant());
}
}
