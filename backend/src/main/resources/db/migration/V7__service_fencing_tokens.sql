CREATE TABLE service_fencing_tokens (
    service_name  VARCHAR(64) PRIMARY KEY,
    current_token BIGINT NOT NULL DEFAULT 0 CHECK (current_token >= 0),
    updated_at    TIMESTAMPTZ NOT NULL DEFAULT now()
);

-- Initialize one fencing-token record for every existing logical service.
INSERT INTO service_fencing_tokens (service_name, current_token)
SELECT DISTINCT service_name, 0
FROM service_nodes;

-- Every remediation action records the ownership generation that authorized it.
ALTER TABLE remediation_actions
    ADD COLUMN fencing_token BIGINT NOT NULL DEFAULT 0
    CHECK (fencing_token >= 0);