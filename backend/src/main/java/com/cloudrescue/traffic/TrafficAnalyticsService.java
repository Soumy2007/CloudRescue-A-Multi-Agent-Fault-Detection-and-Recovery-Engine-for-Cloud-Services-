
package com.cloudrescue.traffic;

import com.cloudrescue.api.Dtos.PageDto;
import com.cloudrescue.api.Dtos.TrafficHistoryDto;
import com.cloudrescue.api.Dtos.TrafficStatsDto;

import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;

import java.util.List;

@Service
public class TrafficAnalyticsService {

    private final TrafficRequestRepository repository;

    public TrafficAnalyticsService(
            TrafficRequestRepository repository) {
        this.repository = repository;
    }

    public PageDto<TrafficHistoryDto> history(int page, int size) {

        int safePage = Math.max(0, page);
        int safeSize = Math.min(Math.max(1, size), 100);

        List<TrafficHistoryDto> items =
                repository.findAllByOrderByRequestedAtDesc(
                        PageRequest.of(safePage, safeSize)
                ).stream()
                        .map(TrafficHistoryDto::of)
                        .toList();

        return new PageDto<>(
                items,
                safePage,
                safeSize,
                repository.count()
        );
    }

    public TrafficStatsDto stats() {

        long total = repository.count();
        long successful = repository.countBySuccess(true);
        long failed = repository.countBySuccess(false);

        double successRate = total == 0
                ? 0.0
                : (successful * 100.0) / total;

        Double average = repository.averageLatencyMs();

        return new TrafficStatsDto(
                total,
                successful,
                failed,
                successRate,
                average == null ? 0.0 : average,
                repository.countByRegion("A"),
                repository.countByRegion("B")
        );
    }
}
