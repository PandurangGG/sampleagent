package com.example.sampleagent.dcrm.model;

import java.time.Instant;
import java.util.Map;

public class DashboardMetrics {
    private Instant snapshotAt;
    private long pendingDataConcerns;
    private long pendingSubtasks;
    private long pendingActions;
    private long closedDataConcerns;
    private Map<String, Long> phaseDistribution;
    private long criticalAgingCount;
    private long warningAgingCount;
    private double slaBreachRate7d;
    private double avgCycleTimeDays;

    public DashboardMetrics() {
        this.snapshotAt = Instant.now();
    }

    public Instant getSnapshotAt() { return snapshotAt; }
    public void setSnapshotAt(Instant snapshotAt) { this.snapshotAt = snapshotAt; }
    public long getPendingDataConcerns() { return pendingDataConcerns; }
    public void setPendingDataConcerns(long pendingDataConcerns) { this.pendingDataConcerns = pendingDataConcerns; }
    public long getPendingSubtasks() { return pendingSubtasks; }
    public void setPendingSubtasks(long pendingSubtasks) { this.pendingSubtasks = pendingSubtasks; }
    public long getPendingActions() { return pendingActions; }
    public void setPendingActions(long pendingActions) { this.pendingActions = pendingActions; }
    public long getClosedDataConcerns() { return closedDataConcerns; }
    public void setClosedDataConcerns(long closedDataConcerns) { this.closedDataConcerns = closedDataConcerns; }
    public Map<String, Long> getPhaseDistribution() { return phaseDistribution; }
    public void setPhaseDistribution(Map<String, Long> phaseDistribution) { this.phaseDistribution = phaseDistribution; }
    public long getCriticalAgingCount() { return criticalAgingCount; }
    public void setCriticalAgingCount(long criticalAgingCount) { this.criticalAgingCount = criticalAgingCount; }
    public long getWarningAgingCount() { return warningAgingCount; }
    public void setWarningAgingCount(long warningAgingCount) { this.warningAgingCount = warningAgingCount; }
    public double getSlaBreachRate7d() { return slaBreachRate7d; }
    public void setSlaBreachRate7d(double slaBreachRate7d) { this.slaBreachRate7d = slaBreachRate7d; }
    public double getAvgCycleTimeDays() { return avgCycleTimeDays; }
    public void setAvgCycleTimeDays(double avgCycleTimeDays) { this.avgCycleTimeDays = avgCycleTimeDays; }
}
