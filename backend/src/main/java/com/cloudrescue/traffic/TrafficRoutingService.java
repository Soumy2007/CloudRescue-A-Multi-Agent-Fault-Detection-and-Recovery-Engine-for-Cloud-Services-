
package com.cloudrescue.traffic;

import com.cloudrescue.api.Dtos.TrafficResponse;
import com.cloudrescue.simulator.HealthResult;
import com.cloudrescue.simulator.ServiceNode;
import com.cloudrescue.simulator.ServiceNodeRepository;
import com.cloudrescue.simulator.SimulatorService;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.time.Instant;

@Service
public class TrafficRoutingService {

    private final ServiceNodeRepository nodes;
    private final SimulatorService simulator;
    private final TrafficRequestRepository trafficRepository;

    public TrafficRoutingService(
            ServiceNodeRepository nodes,
            SimulatorService simulator,
            TrafficRequestRepository trafficRepository) {
        this.nodes = nodes;
        this.simulator = simulator;
        this.trafficRepository = trafficRepository;
    }

    public TrafficResponse routeRequest(String serviceName) {

        // 1. Find the currently active node
        ServiceNode activeNode = nodes
                .findByServiceNameAndActiveTrue(serviceName)
                .orElseThrow(() -> new ResponseStatusException(
                        HttpStatus.NOT_FOUND,
                        "No active node found for " + serviceName
                ));

        // 2. Simulate sending a request to that node
        HealthResult result = simulator.probe(activeNode, 1000);

        // 3. Build the response message
        String message = result.ok()
                ? "Request successfully served by Region " + activeNode.region
                : "Active node is unavailable in Region " + activeNode.region;

        // 4. Save traffic request in PostgreSQL
        TrafficRequest request = new TrafficRequest();

        request.serviceName = activeNode.serviceName;
        request.nodeId = activeNode.id;
        request.region = activeNode.region;
        request.success = result.ok();
        request.status = result.status();
        request.latencyMs = result.latencyMs();
        request.message = message;
        request.requestedAt = Instant.now();

        trafficRepository.save(request);

        // 5. Return the existing API response
        return new TrafficResponse(
                activeNode.serviceName,
                activeNode.id,
                activeNode.region,
                result.ok(),
                result.status(),
                result.latencyMs(),
                message
        );
    }
}
