package com.example.sampleagent.dcrm.model;

public enum AgingStatus {
    HEALTHY, WARNING, CRITICAL;

    public static AgingStatus compute(int agingDays, Priority priority) {
        if (agingDays >= priority.slaDays()) return CRITICAL;
        if (agingDays >= priority.warningThresholdDays()) return WARNING;
        return HEALTHY;
    }
}
