package com.cloudrescue.remediation;

import java.util.concurrent.atomic.AtomicReference;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.cloudrescue.simulator.AckLostException;

import org.springframework.transaction.TransactionDefinition;

import java.time.Clock;
import java.util.Objects;
import java.util.function.Supplier;

@Service
public class FencingService {

    private final ServiceFencingTokenRepository repository;
    private final TransactionTemplate issueTx;
    private final TransactionTemplate operationTx;
    private final Clock clock;

    public FencingService(
            ServiceFencingTokenRepository repository,
            PlatformTransactionManager txManager,
            Clock clock) {

        this.repository = repository;
        this.issueTx = new TransactionTemplate(txManager);
        this.issueTx.setPropagationBehavior(
               TransactionDefinition.PROPAGATION_REQUIRES_NEW
);

        this.operationTx = new TransactionTemplate(txManager);
        this.operationTx.setPropagationBehavior(
               TransactionDefinition.PROPAGATION_REQUIRED
);
        this.clock = clock;
    }

    // Allocate a new fencing token for a service.
    public long issueToken(String serviceName) {

        Long token = issueTx.execute(status -> {
            ServiceFencingToken record =
                    repository.findByServiceNameForUpdate(serviceName)
                            .orElseThrow(() ->
                                    new IllegalStateException(
                                            "Fencing record not found: " + serviceName));

            record.currentToken = Math.addExact(record.currentToken, 1);
            record.updatedAt = clock.instant();

            repository.saveAndFlush(record);

            return record.currentToken;
        });

        return Objects.requireNonNull(token);
    }

    // Validate the token and hold the database lock during the operation.
   public <T> T executeWithToken(
        String serviceName,
        long token,
        Supplier<T> operation) {

    AtomicReference<AckLostException> ackLost = new AtomicReference<>();

    T result = operationTx.execute(status -> {

        ServiceFencingToken record =
                repository.findByServiceNameForUpdate(serviceName)
                        .orElseThrow(() ->
                                new IllegalStateException(
                                        "Fencing record not found: " + serviceName));

        if (record.currentToken != token) {
            throw new StaleFencingTokenException(
                    "Stale fencing token " + token
                            + " for service " + serviceName
                            + "; current token is " + record.currentToken);
        }

        try {
            return operation.get();
        } catch (AckLostException e) {
            ackLost.set(e);
            return null;
        }
    });

    if (ackLost.get() != null) {
        throw ackLost.get();
    }

    return Objects.requireNonNull(result);
}
}