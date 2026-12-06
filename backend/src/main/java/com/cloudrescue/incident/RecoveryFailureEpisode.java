
package com.cloudrescue.incident;

import jakarta.persistence.*;
import java.time.Instant;

@Entity
@Table(name = "recovery_failure_episodes")
public class RecoveryFailureEpisode {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    public Long id;

    @Column(nullable = false, length = 64)
    public String serviceName;

    public Long faultInjectionId;

    @Column(nullable = false)
    public int attemptsUsed = 0;

    @Column(nullable = false)
    public int maxAttempts;

    @Column(nullable = false)
    public boolean active = true;

    @Column(nullable = false)
    public Instant startedAt;

    public Instant resolvedAt;

    @Version
    @Column(nullable = false)
    public Long version;
}
