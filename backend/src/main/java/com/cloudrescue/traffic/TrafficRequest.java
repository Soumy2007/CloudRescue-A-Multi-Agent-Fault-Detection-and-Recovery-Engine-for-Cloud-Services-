package com.cloudrescue.traffic;

import jakarta.persistence.*;
import java.time.Instant;

@Entity
@Table(name = "traffic_requests")
public class TrafficRequest {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    public Long id;

    @Column(name = "service_name", nullable = false)
    public String serviceName;

    @Column(name = "node_id", nullable = false)
    public Long nodeId;

    @Column(nullable = false)
    public String region;

    @Column(nullable = false)
    public boolean success;

    @Column(nullable = false)
    public int status;

    @Column(name = "latency_ms", nullable = false)
    public int latencyMs;

    public String message;

    @Column(name = "requested_at", nullable = false)
    public Instant requestedAt;
}
