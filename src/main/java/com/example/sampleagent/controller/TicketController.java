package com.example.sampleagent.controller;

import com.example.sampleagent.model.DataTicket;
import com.example.sampleagent.service.BankingAgentService;
import com.example.sampleagent.service.TicketService;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.io.IOException;
import java.util.List;
import java.util.Map;

/**
 * REST endpoints for the banking data concern ticket system.
 *
 * Agentic topics demonstrated:
 *  - POST /api/tickets/{id}/analyze  — blocking agentic loop (ReAct pattern with tool use)
 *  - GET  /api/tickets/{id}/stream   — streaming agentic analysis via SSE
 */
@RestController
@RequestMapping("/api/tickets")
public class TicketController {

    private final TicketService ticketService;
    private final BankingAgentService bankingAgentService;

    public TicketController(TicketService ticketService, BankingAgentService bankingAgentService) {
        this.ticketService = ticketService;
        this.bankingAgentService = bankingAgentService;
    }

    // ── CRUD ──────────────────────────────────────────────────────────────────

    @GetMapping
    public ResponseEntity<List<DataTicket>> listTickets() {
        return ResponseEntity.ok(ticketService.getAll());
    }

    @GetMapping("/{id}")
    public ResponseEntity<DataTicket> getTicket(@PathVariable String id) {
        DataTicket ticket = ticketService.getById(id);
        if (ticket == null) {
            return ResponseEntity.notFound().build();
        }
        return ResponseEntity.ok(ticket);
    }

    @PostMapping
    public ResponseEntity<DataTicket> createTicket(@RequestBody DataTicket ticket) {
        DataTicket created = ticketService.create(ticket);
        return ResponseEntity.ok(created);
    }

    // ── Agentic analysis — blocking ───────────────────────────────────────────

    /**
     * Triggers the full agentic analysis loop for a ticket.
     * Claude will autonomously: look up the ticket, classify the issue,
     * check compliance rules, generate a remediation plan, update status,
     * and create audit log entries — all via tool calls in a ReAct loop.
     */
    @PostMapping("/{id}/analyze")
    public ResponseEntity<Map<String, Object>> analyzeTicket(@PathVariable String id) {
        DataTicket ticket = ticketService.getById(id);
        if (ticket == null) {
            return ResponseEntity.notFound().build();
        }

        String analysis = bankingAgentService.analyzeTicket(id);

        // Reload ticket to include all updates made during agentic loop
        DataTicket updated = ticketService.getById(id);
        return ResponseEntity.ok(Map.of(
                "ticketId", id,
                "analysis", analysis,
                "updatedStatus", updated.getStatus().name(),
                "remediationSummary", updated.getRemediationSummary() != null
                        ? updated.getRemediationSummary() : "",
                "auditLogEntries", updated.getAuditLog().size()
        ));
    }

    // ── Agentic analysis — streaming SSE ──────────────────────────────────────

    /**
     * Streams the agentic analysis in real-time via Server-Sent Events.
     * Clients receive tokens as Claude reasons through the compliance workflow,
     * including tool call notifications and final analysis text.
     */
    @GetMapping(value = "/{id}/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public SseEmitter streamAnalysis(@PathVariable String id) {
        DataTicket ticket = ticketService.getById(id);
        if (ticket == null) {
            SseEmitter emitter = new SseEmitter();
            try {
                emitter.send(SseEmitter.event().data("error: ticket not found"));
            } catch (IOException ignored) { }
            emitter.complete();
            return emitter;
        }

        SseEmitter emitter = new SseEmitter(120_000L);

        // Virtual thread (Java 21) — blocking SDK calls off the Tomcat thread pool
        Thread.ofVirtual().start(() -> {
            try {
                emitter.send(SseEmitter.event()
                        .data("Starting agentic compliance analysis for ticket: " + id + "\n\n"));

                bankingAgentService.streamAnalysis(id, chunk -> {
                    try {
                        emitter.send(SseEmitter.event().data(chunk));
                    } catch (IOException e) {
                        emitter.completeWithError(e);
                    }
                });

                // Emit final ticket state
                DataTicket updated = ticketService.getById(id);
                emitter.send(SseEmitter.event().data(
                        "\n\n---\n**Analysis complete.** Ticket status: " +
                        updated.getStatus().name() + " | Audit entries: " +
                        updated.getAuditLog().size()
                ));
                emitter.complete();
            } catch (Exception e) {
                emitter.completeWithError(e);
            }
        });

        return emitter;
    }
}
