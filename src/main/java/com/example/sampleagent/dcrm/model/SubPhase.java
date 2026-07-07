package com.example.sampleagent.dcrm.model;

public enum SubPhase {
    // Intake
    SCREEN("Screen"),
    SCREEN_RETURNED("Screen (Returned Data)"),

    // RCA
    RCA_IN_PROGRESS("RCA In Progress"),
    RCA_REVIEW("RCA Under Review"),

    // Impact Assessment
    IA_IN_PROGRESS("IA In Progress"),
    IA_APPROVED("IA Approved"),

    // Remediation
    PLAN_CREATION("Plan Creation"),
    IN_EXECUTION("In Execution"),
    VERIFICATION("Verification"),

    // Disposition
    UNDER_REVIEW("Under Review"),
    ACCEPTED("Accepted"),
    REJECTED("Rejected"),
    WAIVER_PENDING("Waiver Pending"),

    // Closure Review / Closed
    FINAL_REVIEW("Final Review"),
    CLOSED("Closed");

    public final String label;

    SubPhase(String label) { this.label = label; }
}
