
package com.cloudrescue.incident;

import com.cloudrescue.PostgresIT;
import com.cloudrescue.policy.FailureType;
import com.cloudrescue.simulator.ServiceNode;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Duration;
import java.time.Instant;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest(properties = {
        "cloudrescue.workers.enabled=false"
})
class RecoveryBudgetRollbackIT extends PostgresIT {

    @Autowired
    RecoveryBudgetService recoveryBudgetService;

    @Autowired
    RecoveryFailureEpisodeRepository episodes;

    @Autowired
    PlatformTransactionManager transactionManager;

    @Test
    void ineligibleIncidentDoesNotConsumeReservedAttempt() {

        String serviceName = "rollback-" +
                UUID.randomUUID().toString().replace("-", "");

        ServiceNode node = new ServiceNode();
        node.serviceName = serviceName;

        TransactionTemplate transaction =
                new TransactionTemplate(transactionManager);

        try {
            // Create and commit an episode with zero attempts.
            transaction.executeWithoutResult(status ->
                    episodes.createActiveEpisodeIfAbsent(
                            serviceName,
                            null,
                            3,
                            Instant.now()
                    )
            );

            RecoveryFailureEpisode before =
                    episodes.findFirstByServiceNameAndActiveTrue(serviceName)
                            .orElseThrow();

            assertEquals(0, before.attemptsUsed);

            // No incident exists, so reopening must fail.
            assertThrows(RuntimeException.class, () ->
                    recoveryBudgetService.tryReopen(
                            node,
                            FailureType.UNAVAILABLE,
                            "COST_AWARE",
                            null,
                            3,
                            Duration.ZERO
                    )
            );

            // The reserved attempt must have been rolled back.
            RecoveryFailureEpisode after =
                    episodes.findFirstByServiceNameAndActiveTrue(serviceName)
                            .orElseThrow();

            assertEquals(0, after.attemptsUsed,
                    "Failed reopening must not consume an attempt");

            assertTrue(after.active);

        } finally {
            jdbc.update(
                    "DELETE FROM recovery_failure_episodes WHERE service_name = ?",
                    serviceName
            );
        }
    }
}
