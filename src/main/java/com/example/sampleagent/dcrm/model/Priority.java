package com.example.sampleagent.dcrm.model;

public enum Priority {
    P1, P2, P3, P4;

    public int slaDays() {
        return switch (this) {
            case P1 -> 5;
            case P2 -> 15;
            case P3 -> 30;
            case P4 -> 60;
        };
    }

    public int warningThresholdDays() {
        return switch (this) {
            case P1 -> 4;
            case P2 -> 12;
            case P3 -> 24;
            case P4 -> 48;
        };
    }
}
