
package com.cloudrescue.incident;

import com.cloudrescue.CloudRescueApplication;
import com.cloudrescue.PostgresIT;
import org.junit.jupiter.api.Test;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.time.Instant;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class RecoveryBudgetRestartIT {

    private ConfigurableApplicationContext startApplication() {
        return new SpringApplicationBuilder(CloudRescueApplication.class)
                .web(WebApplicationType.NONE)
                .run(
                        "--spring.datasource.url=" + PostgresIT.PG.getJdbcUrl(),
                        "--spring.datasource.username=" + PostgresIT.PG.getUsername(),
                        "--spring.datasource.password=" + PostgresIT.PG.getPassword(),
                        "--cloudrescue.workers.enabled=false",
                        "--spring.main.web-application-type=none"
                );
    }

    @Test
    void retryBudgetSurvivesApplicationContextRestart() throws Exception {

        String serviceName = "restart-" +
                UUID.randomUUID().toString().replace("-", "");

        try {
            Long episodeId;

            // FIRST APPLICATION CONTEXT
            try (ConfigurableApplicationContext first = startApplication()) {

                RecoveryFailureEpisodeRepository repository =
                        first.getBean(RecoveryFailureEpisodeRepository.class);

                TransactionTemplate transaction = new TransactionTemplate(
                        first.getBean(PlatformTransactionManager.class));

                episodeId = transaction.execute(status -> {

                    repository.createActiveEpisodeIfAbsent(
                            serviceName, null, 3, Instant.now());

                    RecoveryFailureEpisode episode =
                            repository.findFirstByServiceNameAndActiveTrue(serviceName)
                                    .orElseThrow();

                    assertEquals(1,
                            repository.reserveAttempt(episode.id).orElseThrow());

                    return episode.id;
                });

                assertNotNull(episodeId);
            }

            // FIRST CONTEXT CLOSED. POSTGRESQL REMAINS RUNNING.

            // SECOND APPLICATION CONTEXT
            try (ConfigurableApplicationContext second = startApplication()) {

                RecoveryFailureEpisodeRepository repository =
                        second.getBean(RecoveryFailureEpisodeRepository.class);

                TransactionTemplate transaction = new TransactionTemplate(
                        second.getBean(PlatformTransactionManager.class));

                transaction.executeWithoutResult(status -> {

                    RecoveryFailureEpisode episode =
                            repository.findFirstByServiceNameAndActiveTrue(serviceName)
                                    .orElseThrow();

                    assertEquals(episodeId, episode.id);
                    assertEquals(1, episode.attemptsUsed,
                            "Attempt count must survive application restart");

                    assertEquals(3, episode.maxAttempts);
                    assertTrue(episode.active);

                    assertEquals(2,
                            repository.reserveAttempt(episode.id).orElseThrow());

                    assertEquals(3,
                            repository.reserveAttempt(episode.id).orElseThrow());

                    assertTrue(
                            repository.reserveAttempt(episode.id).isEmpty(),
                            "A fourth attempt must be rejected");
                });
            }

        } finally {
            // Clean up only this test's episode.
            try (var connection = DriverManager.getConnection(
                    PostgresIT.PG.getJdbcUrl(),
                    PostgresIT.PG.getUsername(),
                    PostgresIT.PG.getPassword());
                 PreparedStatement statement = connection.prepareStatement(
                         "DELETE FROM recovery_failure_episodes WHERE service_name = ?")) {

                statement.setString(1, serviceName);
                statement.executeUpdate();
            }
        }
    }
}
