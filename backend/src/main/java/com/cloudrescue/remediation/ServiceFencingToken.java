package com.cloudrescue.remediation;

import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Column;

import java.time.Instant;

@Entity
@Table(name = "service_fencing_tokens")
public class ServiceFencingToken {

    @Id
    @Column(name = "service_name", length = 64)
    public String serviceName;

    @Column(name = "current_token", nullable = false)
    public long currentToken;

    @Column(name = "updated_at", nullable = false)
    public Instant updatedAt;
}