package com.example.sampleagent.dcrm.model;

public class CausalChainEntry {
    private int why;
    private String finding;

    public CausalChainEntry() {}

    public CausalChainEntry(int why, String finding) {
        this.why = why;
        this.finding = finding;
    }

    public int getWhy() { return why; }
    public void setWhy(int why) { this.why = why; }
    public String getFinding() { return finding; }
    public void setFinding(String finding) { this.finding = finding; }
}
