package com.example.sampleagent.dcrm.model;

public enum Phase {
    INTAKE("Intake"),
    RCA("RCA"),
    IMPACT_ASSESSMENT("Impact Assessment"),
    REMEDIATION("Remediation"),
    HISTORICAL_REMEDIATION("Historical Impact Remediation"),
    DISPOSITION("Disposition"),
    CLOSURE_REVIEW("Closure Review"),
    CLOSED("Closed");

    public final String label;

    Phase(String label) { this.label = label; }
}
