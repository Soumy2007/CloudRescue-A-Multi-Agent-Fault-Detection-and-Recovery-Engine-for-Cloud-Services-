
package com.cloudrescue.incident;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.Optional;

public interface RecoveryFailureEpisodeRepository
        extends JpaRepository<RecoveryFailureEpisode, Long> {

    Optional<RecoveryFailureEpisode> findFirstByServiceNameAndActiveTrue(
            String serviceName
    );

    @Query(value = """
        WITH updated AS (
            UPDATE recovery_failure_episodes
            SET attempts_used = attempts_used + 1,
                version = version + 1
            WHERE id = :episodeId
              AND active = TRUE
              AND attempts_used < max_attempts
            RETURNING attempts_used
        )
        SELECT attempts_used FROM updated
        """, nativeQuery = true)
Optional<Integer> reserveAttempt(@Param("episodeId") Long episodeId);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query(value = """
            UPDATE recovery_failure_episodes
            SET active = FALSE,
                resolved_at = :resolvedAt,
                version = version + 1
            WHERE service_name = :serviceName
              AND active = TRUE
            """, nativeQuery = true)
    int resolveActiveEpisode(
            @Param("serviceName") String serviceName,
            @Param("resolvedAt") Instant resolvedAt);

      @Modifying
@Query(value = """
        INSERT INTO recovery_failure_episodes (
            service_name,
            fault_injection_id,
            attempts_used,
            max_attempts,
            active,
            started_at,
            version
        )
        VALUES (
            :serviceName,
            :faultInjectionId,
            0,
            :maxAttempts,
            TRUE,
            :startedAt,
            0
        )
        ON CONFLICT (service_name) WHERE active = TRUE
        DO NOTHING
        """, nativeQuery = true)
int createActiveEpisodeIfAbsent(
        @Param("serviceName") String serviceName,
        @Param("faultInjectionId") Long faultInjectionId,
        @Param("maxAttempts") int maxAttempts,
        @Param("startedAt") Instant startedAt
);

@Modifying
@Query(value = """
        UPDATE recovery_failure_episodes
        SET fault_injection_id = COALESCE(:faultInjectionId, fault_injection_id),
            version = version + 1
        WHERE service_name = :serviceName
          AND active = TRUE
        """, nativeQuery = true)
int updateActiveEpisodeFault(
        @Param("serviceName") String serviceName,
        @Param("faultInjectionId") Long faultInjectionId
);
}
