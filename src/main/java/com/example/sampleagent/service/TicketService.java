package com.example.sampleagent.service;

import com.example.sampleagent.model.DataIssueType;
import com.example.sampleagent.model.DataTicket;
import com.example.sampleagent.model.TicketSeverity;
import com.example.sampleagent.model.TicketStatus;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

@Service
public class TicketService {

    private final Map<String, DataTicket> store = new ConcurrentHashMap<>();
    private final AtomicInteger idCounter = new AtomicInteger(100);

    public TicketService() {
        seedSampleTickets();
    }

    public DataTicket getById(String id) {
        return store.get(id);
    }

    public List<DataTicket> getAll() {
        return new ArrayList<>(store.values());
    }

    public DataTicket create(DataTicket ticket) {
        if (ticket.getId() == null || ticket.getId().isBlank()) {
            ticket.setId("TKT-" + idCounter.getAndIncrement());
        }
        if (ticket.getCreatedAt() == null) ticket.setCreatedAt(Instant.now());
        if (ticket.getUpdatedAt() == null) ticket.setUpdatedAt(Instant.now());
        if (ticket.getStatus() == null) ticket.setStatus(TicketStatus.OPEN);
        if (ticket.getIssueType() == null) ticket.setIssueType(DataIssueType.UNKNOWN);
        if (ticket.getSeverity() == null) ticket.setSeverity(TicketSeverity.MEDIUM);
        store.put(ticket.getId(), ticket);
        return ticket;
    }

    public DataTicket update(DataTicket ticket) {
        ticket.setUpdatedAt(Instant.now());
        store.put(ticket.getId(), ticket);
        return ticket;
    }

    public void addAuditLog(String ticketId, String entry) {
        DataTicket ticket = store.get(ticketId);
        if (ticket != null) {
            ticket.addAuditEntry("[" + Instant.now() + "] " + entry);
        }
    }

    private void seedSampleTickets() {
        // TKT-001: PII exposure in transaction logs
        DataTicket t1 = new DataTicket();
        t1.setId("TKT-001");
        t1.setTitle("Customer SSN visible in transaction audit logs");
        t1.setDescription(
            "During a routine log review, engineers discovered that customer Social Security Numbers " +
            "are being written in plaintext to the transaction audit trail database. Logs dating back " +
            "6 months have been identified. This affects the retail banking transaction pipeline and " +
            "potentially exposes PII for all customers who completed wire transfers.");
        t1.setReportedBy("security-audit-bot@bank.internal");
        t1.setAffectedSystem("transaction-audit-service");
        t1.setAffectedDataSet("txn_audit_log table in audit-db");
        t1.setEstimatedAffectedRecords(847_200);
        t1.setSeverity(TicketSeverity.CRITICAL);
        t1.setStatus(TicketStatus.OPEN);
        t1.setIssueType(DataIssueType.PII_EXPOSURE);
        t1.setCreatedAt(Instant.parse("2026-06-28T09:14:00Z"));
        t1.setUpdatedAt(Instant.parse("2026-06-28T09:14:00Z"));
        t1.addAuditEntry("[2026-06-28T09:14:00Z] Ticket created by security-audit-bot");
        store.put(t1.getId(), t1);

        // TKT-002: Data quality — duplicate customer records after migration
        DataTicket t2 = new DataTicket();
        t2.setId("TKT-002");
        t2.setTitle("Duplicate customer records introduced by core-banking migration");
        t2.setDescription(
            "The recent migration from legacy core-banking (Fiserv) to the new in-house platform " +
            "introduced duplicate customer records. Approximately 12,400 customers now have two active " +
            "account profiles. Downstream systems (credit scoring, KYC) are receiving conflicting data " +
            "for these customers, causing incorrect credit limit decisions.");
        t2.setReportedBy("data-ops-team@bank.internal");
        t2.setAffectedSystem("core-banking-platform");
        t2.setAffectedDataSet("customers table in core-db");
        t2.setEstimatedAffectedRecords(12_400);
        t2.setSeverity(TicketSeverity.HIGH);
        t2.setStatus(TicketStatus.OPEN);
        t2.setIssueType(DataIssueType.DUPLICATE_RECORDS);
        t2.setCreatedAt(Instant.parse("2026-07-01T14:30:00Z"));
        t2.setUpdatedAt(Instant.parse("2026-07-01T14:30:00Z"));
        t2.addAuditEntry("[2026-07-01T14:30:00Z] Ticket created by data-ops-team");
        store.put(t2.getId(), t2);

        // TKT-003: Unauthorized access to mortgage data
        DataTicket t3 = new DataTicket();
        t3.setId("TKT-003");
        t3.setTitle("Unauthorized access to mortgage customer financial data");
        t3.setDescription(
            "Access logs from the mortgage data warehouse show that a contractor account " +
            "(contractor-id: CTR-7821) accessed approximately 3,100 mortgage customer records " +
            "outside of their authorized scope. The contractor's project ended on June 15th, " +
            "but the access token was never revoked. Data accessed includes income records, " +
            "credit scores, and property valuations.");
        t3.setReportedBy("iam-monitoring@bank.internal");
        t3.setAffectedSystem("mortgage-data-warehouse");
        t3.setAffectedDataSet("mortgage_applications and customer_financials tables");
        t3.setEstimatedAffectedRecords(3_100);
        t3.setSeverity(TicketSeverity.CRITICAL);
        t3.setStatus(TicketStatus.OPEN);
        t3.setIssueType(DataIssueType.UNAUTHORIZED_ACCESS);
        t3.setCreatedAt(Instant.parse("2026-07-05T22:47:00Z"));
        t3.setUpdatedAt(Instant.parse("2026-07-05T22:47:00Z"));
        t3.addAuditEntry("[2026-07-05T22:47:00Z] Ticket created by iam-monitoring system");
        store.put(t3.getId(), t3);

        // TKT-004: Stale reference data in interest rate tables
        DataTicket t4 = new DataTicket();
        t4.setId("TKT-004");
        t4.setTitle("Stale interest rate reference data causing incorrect loan pricing");
        t4.setDescription(
            "The interest rate reference table (ref.interest_rates) has not been updated since " +
            "May 15th, 2026. The Fed changed rates on June 12th. New loan originations processed " +
            "between June 12th and today have been priced using the old rate. This may constitute " +
            "a material error in financial reporting under SOX Section 302.");
        t4.setReportedBy("loan-operations@bank.internal");
        t4.setAffectedSystem("loan-origination-system");
        t4.setAffectedDataSet("ref.interest_rates table");
        t4.setEstimatedAffectedRecords(2_890);
        t4.setSeverity(TicketSeverity.HIGH);
        t4.setStatus(TicketStatus.OPEN);
        t4.setIssueType(DataIssueType.STALE_DATA);
        t4.setCreatedAt(Instant.parse("2026-07-06T08:00:00Z"));
        t4.setUpdatedAt(Instant.parse("2026-07-06T08:00:00Z"));
        t4.addAuditEntry("[2026-07-06T08:00:00Z] Ticket created by loan-operations team");
        store.put(t4.getId(), t4);
    }
}
