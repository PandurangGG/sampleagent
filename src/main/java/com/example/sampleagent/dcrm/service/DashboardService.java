package com.example.sampleagent.dcrm.service;

import com.example.sampleagent.dcrm.model.*;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

@Service
public class DashboardService {

    private final DataConcernService dataService;
    private final AgentMessageBus messageBus;

    public DashboardService(DataConcernService dataService, AgentMessageBus messageBus) {
        this.dataService = dataService;
        this.messageBus = messageBus;
    }

    public DashboardMetrics buildMetrics() {
        DashboardMetrics m = new DashboardMetrics();

        List<DataConcern> all = dataService.getAll();

        long active = all.stream().filter(c -> c.getPhase() != Phase.CLOSED).count();
        long closed = all.stream().filter(c -> c.getPhase() == Phase.CLOSED).count();

        long pendingSubtasks = dataService.countSubtasksByStatus("OPEN")
                + dataService.countSubtasksByStatus("IN_PROGRESS")
                + dataService.countSubtasksByStatus("BLOCKED");

        long pendingActions = all.stream()
                .filter(c -> c.getPhase() != Phase.CLOSED)
                .mapToLong(c -> c.getActionIds().size())
                .sum();

        long criticalAging = all.stream()
                .filter(c -> c.getAgingStatus() == AgingStatus.CRITICAL)
                .count();

        long warningAging = all.stream()
                .filter(c -> c.getAgingStatus() == AgingStatus.WARNING)
                .count();

        double avgCycle = all.stream()
                .filter(c -> c.getPhase() == Phase.CLOSED && c.getClosedAt() != null && c.getCreatedAt() != null)
                .mapToLong(c -> java.time.Duration.between(c.getCreatedAt(), c.getClosedAt()).toDays())
                .average()
                .orElse(0.0);

        double slaBreachRate = active == 0 ? 0.0
                : (double) criticalAging / active;

        m.setPendingDataConcerns(active);
        m.setPendingSubtasks(pendingSubtasks);
        m.setPendingActions(pendingActions);
        m.setClosedDataConcerns(closed);
        m.setPhaseDistribution(dataService.phaseDistribution());
        m.setCriticalAgingCount(criticalAging);
        m.setWarningAgingCount(warningAging);
        m.setSlaBreachRate7d(Math.round(slaBreachRate * 1000.0) / 10.0);
        m.setAvgCycleTimeDays(Math.round(avgCycle * 10.0) / 10.0);
        return m;
    }

    public Map<String, Long> phaseDistribution() {
        return dataService.phaseDistribution();
    }

    public Map<String, Long> agingBreakdown() {
        List<DataConcern> active = dataService.getAll().stream()
                .filter(c -> c.getPhase() != Phase.CLOSED)
                .collect(Collectors.toList());

        return Map.of(
                "HEALTHY", active.stream().filter(c -> c.getAgingStatus() == AgingStatus.HEALTHY).count(),
                "WARNING", active.stream().filter(c -> c.getAgingStatus() == AgingStatus.WARNING).count(),
                "CRITICAL", active.stream().filter(c -> c.getAgingStatus() == AgingStatus.CRITICAL).count()
        );
    }
}
