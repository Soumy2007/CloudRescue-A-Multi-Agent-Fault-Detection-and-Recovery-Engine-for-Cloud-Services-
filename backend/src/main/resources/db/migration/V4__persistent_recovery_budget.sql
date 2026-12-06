

CREATE TABLE recovery_failure_episodes (
    id BIGSERIAL PRIMARY KEY,
    service_name VARCHAR(64) NOT NULL,
    fault_injection_id BIGINT REFERENCES fault_injections(id),
    attempts_used INT NOT NULL DEFAULT 0,
    max_attempts INT NOT NULL,
    active BOOLEAN NOT NULL DEFAULT TRUE,
    started_at TIMESTAMPTZ NOT NULL,
    resolved_at TIMESTAMPTZ,
    version BIGINT NOT NULL DEFAULT 0,

    CONSTRAINT chk_recovery_attempts
        CHECK (attempts_used >= 0 AND max_attempts >= 0),

    CONSTRAINT chk_recovery_episode_state
        CHECK (
            (active = TRUE AND resolved_at IS NULL)
            OR
            (active = FALSE AND resolved_at IS NOT NULL)
        )
);

CREATE UNIQUE INDEX uq_active_recovery_episode_per_service
    ON recovery_failure_episodes(service_name)
    WHERE active = TRUE;

CREATE INDEX idx_recovery_episode_service
    ON recovery_failure_episodes(service_name, started_at DESC);
