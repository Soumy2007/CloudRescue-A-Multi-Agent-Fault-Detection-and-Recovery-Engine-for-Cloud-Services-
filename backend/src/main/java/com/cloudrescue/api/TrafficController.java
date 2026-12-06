
package com.cloudrescue.api;

import com.cloudrescue.api.Dtos.PageDto;
import com.cloudrescue.api.Dtos.TrafficResponse;
import com.cloudrescue.api.Dtos.TrafficHistoryDto;
import com.cloudrescue.api.Dtos.TrafficStatsDto;
import com.cloudrescue.traffic.TrafficRoutingService;
import com.cloudrescue.traffic.TrafficAnalyticsService;

import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/traffic")
public class TrafficController {

    private final TrafficRoutingService routing;
    private final TrafficAnalyticsService analytics;

    public TrafficController(
            TrafficRoutingService routing,
            TrafficAnalyticsService analytics) {
        this.routing = routing;
        this.analytics = analytics;
    }

    @PostMapping("/{serviceName}")
    public TrafficResponse simulateRequest(
            @PathVariable("serviceName") String serviceName) {
        return routing.routeRequest(serviceName);
    }

    @GetMapping("/stats")
    public TrafficStatsDto stats() {
        return analytics.stats();
    }

    @GetMapping("/history")
    public PageDto<TrafficHistoryDto> history(
            @RequestParam(name = "page", defaultValue = "0") int page,
            @RequestParam(name = "size", defaultValue = "20") int size) {
        return analytics.history(page, size);
    }
}
