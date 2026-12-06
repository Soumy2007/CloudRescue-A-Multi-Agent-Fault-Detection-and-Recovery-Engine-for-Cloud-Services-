
package com.cloudrescue.traffic;

import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import java.util.List;

public interface TrafficRequestRepository
        extends JpaRepository<TrafficRequest, Long> {

    List<TrafficRequest> findAllByOrderByRequestedAtDesc(
            Pageable pageable
    );

    long countBySuccess(boolean success);

    long countByRegion(String region);

    long countByServiceName(String serviceName);

    @Query("SELECT COALESCE(AVG(t.latencyMs), 0) FROM TrafficRequest t")
    Double averageLatencyMs();
}
