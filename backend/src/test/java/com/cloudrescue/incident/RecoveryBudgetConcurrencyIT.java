
package com.cloudrescue.incident;

import com.cloudrescue.PostgresIT;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.*;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest(properties = {
        "cloudrescue.workers.enabled=false"
})
class RecoveryBudgetConcurrencyIT extends PostgresIT {

    @Autowired
    RecoveryFailureEpisodeRepository episodes;

    @Autowired
    PlatformTransactionManager transactionManager;

    @Test
    void concurrentReservationsNeverExceedMaximumAttempts() throws Exception {

        String serviceName = "concurrent-" +
                UUID.randomUUID().toString().replace("-", "");

        int maxAttempts = 3;
        int requestCount = 10;

        ExecutorService executor =
                Executors.newFixedThreadPool(requestCount);

        CountDownLatch ready = new CountDownLatch(requestCount);
        CountDownLatch start = new CountDownLatch(1);

        try {
            // Create and commit one active episode.
            TransactionTemplate setupTransaction =
                    new TransactionTemplate(transactionManager);

            setupTransaction.executeWithoutResult(status ->
                    episodes.createActiveEpisodeIfAbsent(
                            serviceName,
                            null,
                            maxAttempts,
                            Instant.now()
                    )
            );

            RecoveryFailureEpisode episode =
                    episodes.findFirstByServiceNameAndActiveTrue(serviceName)
                            .orElseThrow();

            List<Future<Integer>> futures = new ArrayList<>();

            for (int i = 0; i < requestCount; i++) {

                futures.add(executor.submit(() -> {

                    ready.countDown();

                    if (!start.await(10, TimeUnit.SECONDS)) {
                        throw new IllegalStateException(
                                "Concurrent test start timed out");
                    }

                    TransactionTemplate transaction =
                            new TransactionTemplate(transactionManager);

                    return transaction.execute(status ->
                            episodes.reserveAttempt(episode.id).orElse(0)
                    );
                }));
            }

            assertTrue(ready.await(10, TimeUnit.SECONDS),
                    "All worker threads should be ready");

            // Release all requests together.
            start.countDown();

            int successfulReservations = 0;

            for (Future<Integer> future : futures) {
                if (future.get(30, TimeUnit.SECONDS) > 0) {
                    successfulReservations++;
                }
            }

            RecoveryFailureEpisode finalEpisode =
                    episodes.findFirstByServiceNameAndActiveTrue(serviceName)
                            .orElseThrow();

            assertEquals(maxAttempts, successfulReservations,
                    "Exactly the configured number of attempts should succeed");

            assertEquals(maxAttempts, finalEpisode.attemptsUsed,
                    "Concurrent requests must never exceed the retry limit");

            assertTrue(finalEpisode.active);

        } finally {
            executor.shutdownNow();

            jdbc.update(
                    "DELETE FROM recovery_failure_episodes WHERE service_name = ?",
                    serviceName
            );
        }
    }
}
