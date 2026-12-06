CREATE TABLE traffic_requests (
    id           BIGSERIAL PRIMARY KEY,
    service_name VARCHAR(64) NOT NULL,
    node_id      BIGINT NOT NULL REFERENCES service_nodes(id),
    region       VARCHAR(8) NOT NULL CHECK (region IN ('A', 'B')),
    success      BOOLEAN NOT NULL,
    status       INT NOT NULL,
    latency_ms   INT NOT NULL CHECK (latency_ms >= 0),
    message      VARCHAR(500),
    requested_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

CREATE INDEX idx_traffic_requested_at
    ON traffic_requests (requested_at DESC);

CREATE INDEX idx_traffic_service_requested
    ON traffic_requests (service_name, requested_at DESC);

CREATE INDEX idx_traffic_region_requested
    ON traffic_requests (region, requested_at DESC);