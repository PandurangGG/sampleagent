# DCRM — Data Concern Remediation Management System

A production-grade, agentic data-governance platform built on **Spring Boot 3** and the **Anthropic Claude API**. The system automates the end-to-end lifecycle of Data Concerns — from first-pass intake screening through root cause analysis, impact assessment, and remediation — using a multi-agent architecture where specialised Claude-powered agents own each phase and a central orchestrator supervises every state transition.

---

## Table of Contents

1. [Architecture Overview](#architecture-overview)
2. [Tech Stack](#tech-stack)
3. [Project Structure](#project-structure)
4. [Domain Model](#domain-model)
5. [AI Agents](#ai-agents)
6. [REST API Reference](#rest-api-reference)
7. [Dashboard UI](#dashboard-ui)
8. [Getting Started](#getting-started)
9. [Seeded Data](#seeded-data)
10. [Agent Message Bus](#agent-message-bus)

---

## Architecture Overview

```
┌─────────────────────────────────────────────────────────────────────┐
│                        Browser Dashboard                            │
│                     http://localhost:8080                           │
└───────────────────────────┬─────────────────────────────────────────┘
                            │ REST / SSE
┌───────────────────────────▼─────────────────────────────────────────┐
│                    Spring Boot REST Layer                           │
│  DashboardController  ConcernsController  DcrmAgentController       │
└──────────────┬────────────────────────────────────┬─────────────────┘
               │                                    │
       ┌───────▼──────┐                   ┌─────────▼──────────────┐
       │  Data Layer  │                   │   Agent Orchestration  │
       │              │                   │                        │
       │ DataConcern  │◄──────────────────│  AGT-001 Orchestrator  │
       │   Service    │                   │  AGT-002 Intake        │
       │              │                   │  AGT-003 RCA           │
       │  Agent       │◄──────────────────│  AGT-004 Impact        │
       │  MessageBus  │                   │                        │
       └──────────────┘                   └──────────┬─────────────┘
                                                     │ HTTPS
                                          ┌──────────▼─────────────┐
                                          │   Anthropic Claude API │
                                          │  claude-sonnet-4-6     │
                                          └────────────────────────┘
```

Each specialist agent (AGT-002 → AGT-004) performs its work via a **ReAct tool-use loop** — calling domain-specific tools, receiving structured results, reasoning over them, and eventually recording a formal output artifact. On completion it fires a `PHASE_TRANSITION_REQUEST` message to the Orchestrator (AGT-001), which independently evaluates the quality of the work and decides: **APPROVE → REVISE → ESCALATE**.

---

## Tech Stack

| Layer | Technology |
|---|---|
| Runtime | Java 21+, Spring Boot 3.3 |
| AI SDK | `anthropic-java` 2.34.0 (official Anthropic Java SDK) |
| AI Model | `claude-sonnet-4-6` |
| HTTP | Spring MVC + Server-Sent Events (SSE) |
| Build | Maven 3.9 |
| Frontend | Vanilla JS + Tailwind CSS (CDN, no build step) |
| Storage | In-memory (`ConcurrentHashMap`) — no database required |

---

## Project Structure

```
src/main/
├── java/com/example/sampleagent/
│   ├── SampleagentApplication.java          # Spring Boot entry point
│   │
│   ├── dcrm/
│   │   ├── model/                           # 15 domain model classes
│   │   │   ├── DataConcern.java             # Core aggregate root
│   │   │   ├── Phase.java                   # Enum: 7 lifecycle phases
│   │   │   ├── SubPhase.java                # Enum: 15 sub-phases
│   │   │   ├── DCStatus.java                # Enum: 13 concern statuses
│   │   │   ├── Priority.java                # Enum: P1–P4 with SLA days
│   │   │   ├── AgingStatus.java             # Enum: HEALTHY/WARNING/CRITICAL
│   │   │   ├── MessageType.java             # Enum: inter-agent message types
│   │   │   ├── IntakeScreeningResult.java   # AGT-002 output artifact
│   │   │   ├── RcaReport.java               # AGT-003 output artifact
│   │   │   ├── ImpactAssessment.java        # AGT-004 output artifact
│   │   │   ├── AgentMessage.java            # Message bus envelope
│   │   │   ├── PhaseTransition.java         # Audit trail entry
│   │   │   ├── CausalChainEntry.java        # RCA causal step
│   │   │   ├── Subtask.java                 # Remediation task
│   │   │   └── DashboardMetrics.java        # KPI snapshot DTO
│   │   │
│   │   ├── service/
│   │   │   ├── DataConcernService.java      # CRUD + 22 seeded concerns
│   │   │   ├── AgentMessageBus.java         # In-memory pub/sub
│   │   │   ├── DashboardService.java        # KPI computation
│   │   │   ├── OrchestratorAgent.java       # AGT-001: cross-phase supervisor
│   │   │   ├── IntakeAgent.java             # AGT-002: intake screening
│   │   │   ├── RcaAgent.java                # AGT-003: root cause analysis
│   │   │   └── ImpactAssessmentAgent.java   # AGT-004: impact assessment
│   │   │
│   │   └── controller/
│   │       ├── DashboardController.java     # GET /api/v1/dashboard/*
│   │       ├── ConcernsController.java      # CRUD + filtering /api/v1/concerns
│   │       └── DcrmAgentController.java     # Agent trigger endpoints
│   │
│   └── service/
│       ├── BankingAgentService.java         # Original banking agent (ReAct)
│       └── TicketService.java               # Original ticket service
│
├── resources/
│   ├── application.properties
│   └── static/
│       └── index.html                       # Single-page dashboard UI
```

---

## Domain Model

### Data Concern Lifecycle

```
INTAKE ──► RCA ──► IMPACT ASSESSMENT ──► REMEDIATION ──► DISPOSITION ──► CLOSURE REVIEW ──► CLOSED
                                      └──► HISTORICAL REMEDIATION ─────────────────────────────►┘
```

### Phase & Sub-Phase Map

| Phase | Sub-Phases |
|---|---|
| **Intake** | Screen · Screen (Returned) |
| **RCA** | RCA In Progress · RCA Under Review |
| **Impact Assessment** | IA In Progress · IA Approved |
| **Remediation** | Plan Creation · In Execution · Verification |
| **Disposition** | Under Review · Accepted · Rejected · Waiver Pending |
| **Closure Review** | Final Review |
| **Closed** | Closed |

### Priority & SLA

| Priority | Label | SLA Target | Warning Threshold |
|---|---|---|---|
| P1 | Critical | 5 days | 3 days |
| P2 | High | 15 days | 10 days |
| P3 | Medium | 30 days | 20 days |
| P4 | Low | 60 days | 45 days |

### Key Model Classes

**`DataConcern`** — The aggregate root. Holds all lifecycle state including current phase, sub-phase, status, priority, aging, SLA due date, L0/L1 data domain, assignment area, and links to agent output IDs (`intakeScreeningId`, `rcaId`, `impactAssessmentId`).

**`IntakeScreeningResult`** — Output of AGT-002. Records PASS/RETURN decision, classified domain, missing fields, duplicate IDs, priority, SLA due date, and confidence score.

**`RcaReport`** — Output of AGT-003. Records root cause category, summary, causal chain, contributing factors, evidence referenced, systemic issue flag, confidence score, recommended impact scope, and remediation complexity estimate.

**`ImpactAssessment`** — Output of AGT-004. Records affected record/table/system counts, business impact score, downstream systems, regulatory exposure, financial exposure estimate, overall impact score (0–10), impact category, remediation urgency, and executive notification flag.

**`PhaseTransition`** — Immutable audit record of every state change: from/to phase, from/to sub-phase, triggering agent, transition type, notes, and timestamp.

---

## AI Agents

All agents use the **Anthropic Java SDK** with a `claude-sonnet-4-6` model and follow the **ReAct (Reasoning + Acting) pattern**: the model reasons, calls tools, receives structured results, and continues until it reaches a final decision.

---

### AGT-001 — Orchestrator Agent

**File:** `dcrm/service/OrchestratorAgent.java`  
**Role:** Central state-machine supervisor. Receives `PHASE_TRANSITION_REQUEST` messages from specialist agents, evaluates output quality, and decides APPROVE / REQUEST_REVISION / ESCALATE / HOLD.

**Decision rules:**
- `agingDays > 30` AND phase = INTAKE → **ESCALATE** as CRITICAL
- RCA `confidenceScore < 0.70` → **REQUEST_REVISION** from RCA agent
- `impactScore >= 8.0` → **ESCALATE** to human review before Remediation
- All validations pass → **APPROVE** transition

**Tools (6):**

| Tool | Description |
|---|---|
| `get_concern` | Retrieve full concern details including phase, priority, aging, linked output IDs |
| `get_agent_output` | Retrieve specialist agent output (type: INTAKE \| RCA \| IMPACT) |
| `approve_phase_transition` | Approve phase transition, update concern state, notify next agent |
| `request_revision` | Request specialist agent to revise output; sets concern ON_HOLD |
| `escalate_to_human` | Escalate to human reviewer; sets status ESCALATED |
| `record_orchestrator_decision` | Log final decision and rationale to audit trail |

**Endpoints:**
- `POST /api/v1/concerns/{id}/orchestrate` — blocking
- `GET  /api/v1/concerns/{id}/orchestrate/stream` — SSE streaming

---

### AGT-002 — Intake Screening Agent

**File:** `dcrm/service/IntakeAgent.java`  
**Role:** First-pass validation and classification of new Data Concerns. Outputs PASS (→ Screen sub-phase) or RETURN (→ Screen Returned sub-phase).

**PASS criteria:**
- All required fields present: title, description (>50 chars), submittedBy
- No exact duplicates found under active remediation
- Domain classifiable with confidence ≥ 0.75

**Tools (6):**

| Tool | Description |
|---|---|
| `get_concern_details` | Retrieve concern title, description, domain, priority, screening state |
| `validate_metadata` | Check required fields; returns missing fields and quality issues |
| `classify_domain` | Classify L0/L1 data domain and assignment area from title + description |
| `check_for_duplicates` | Compare against active concerns; returns similar concern IDs |
| `calculate_sla` | Set SLA due date based on priority (P1=5d, P2=15d, P3=30d, P4=60d) |
| `record_screening_result` | Record PASS/RETURN decision; fires PHASE_TRANSITION_REQUEST to AGT-001 |

**Endpoints:**
- `POST /api/v1/concerns/{id}/intake` — blocking
- `GET  /api/v1/concerns/{id}/intake/stream` — SSE streaming

---

### AGT-003 — Root Cause Analysis Agent

**File:** `dcrm/service/RcaAgent.java`  
**Role:** Performs structured RCA for concerns that passed Intake. Classifies root cause, builds a causal chain, detects systemic issues, and produces a formal `RcaReport`.

**Root cause categories:** Process · System · Data · Human · External · Unknown

**Confidence score guide:**
- ≥ 0.90 — clear, well-evidenced root cause
- 0.75–0.89 — probable with some uncertainty
- 0.60–0.74 — plausible hypothesis, further investigation recommended
- < 0.60 — insufficient evidence, flag for human review

**Impact scope:** NARROW · MODERATE · BROAD · ENTERPRISE  
**Remediation complexity:** LOW · MEDIUM · HIGH · CRITICAL

**Tools (6):**

| Tool | Description |
|---|---|
| `get_concern_details` | Retrieve full concern including phase history and linked report IDs |
| `get_intake_screening_result` | Retrieve AGT-002 output: domain classification, screening notes, confidence |
| `analyze_root_cause` | Suggest root cause category, contributing factors, impact scope, complexity |
| `identify_causal_chain` | Build ordered sequence of events from origin to discovery |
| `detect_systemic_issues` | Compare against active concerns to identify shared root causes |
| `record_rca_report` | Persist RcaReport; transitions to RCA_UNDER_REVIEW; fires PHASE_TRANSITION_REQUEST |

**Endpoints:**
- `POST /api/v1/concerns/{id}/rca` — blocking
- `GET  /api/v1/concerns/{id}/rca/stream` — SSE streaming

---

### AGT-004 — Impact Assessment Agent

**File:** `dcrm/service/ImpactAssessmentAgent.java`  
**Role:** Quantifies business, regulatory, and financial impact of a concern that has completed RCA. If `overallImpactScore >= 8.0`, the Orchestrator will escalate to human review before approving Remediation.

**Impact score bands (0–10):**
- 0.0–2.9 → LOW — standard timeline
- 3.0–5.9 → MEDIUM — expedited handling
- 6.0–7.9 → HIGH — escalation consideration
- 8.0–10.0 → CRITICAL — escalate to human before Remediation

**Regulatory frameworks evaluated:** GDPR · PCI-DSS · AML/BSA · SOX/Basel · General Financial Services

**Remediation urgency:** STANDARD · EXPEDITED · EMERGENCY

**Tools (6):**

| Tool | Description |
|---|---|
| `get_concern_details` | Retrieve full concern details |
| `get_rca_report` | Retrieve AGT-003 output: root cause, scope recommendation, complexity |
| `assess_record_scope` | Estimate affected record count, table count, system count; historical remediation flag |
| `evaluate_regulatory_exposure` | Map concern to applicable framework; determine breach notification requirements |
| `estimate_financial_exposure` | Calculate remediation cost + data-risk cost; return exposure range + urgency |
| `record_impact_assessment` | Persist ImpactAssessment; fires PHASE_TRANSITION_REQUEST (or ESCALATION if score ≥ 8.0) |

**Endpoints:**
- `POST /api/v1/concerns/{id}/impact` — blocking
- `GET  /api/v1/concerns/{id}/impact/stream` — SSE streaming

---

## REST API Reference

### Dashboard Endpoints

| Method | Path | Description |
|---|---|---|
| GET | `/api/v1/dashboard/metrics` | KPI snapshot: pending, subtasks, actions, closed, phase distribution, aging counts, SLA breach rate |
| GET | `/api/v1/dashboard/phase-distribution` | Count of active concerns per phase |
| GET | `/api/v1/dashboard/aging` | Breakdown by aging status (HEALTHY / WARNING / CRITICAL) |

---

### Concerns Endpoints

| Method | Path | Description |
|---|---|---|
| GET | `/api/v1/concerns` | Paginated list with filters: `phase`, `subPhase`, `priority`, `agingStatus`, `search`, `page`, `pageSize`, `sortBy`, `sortDesc` |
| POST | `/api/v1/concerns` | Create a new Data Concern |
| GET | `/api/v1/concerns/{id}` | Get concern by ID |
| PUT | `/api/v1/concerns/{id}` | Update concern |
| DELETE | `/api/v1/concerns/{id}` | Delete concern |
| GET | `/api/v1/concerns/{id}/screening` | Get IntakeScreeningResult |
| GET | `/api/v1/concerns/{id}/rca` | Get RcaReport |
| GET | `/api/v1/concerns/{id}/impact` | Get ImpactAssessment |
| GET | `/api/v1/concerns/{id}/subtasks` | Get subtasks |
| GET | `/api/v1/concerns/{id}/history` | Get phase transition history |

**Filter examples:**
```
GET /api/v1/concerns?phase=RCA&priority=P1&sortBy=agingDays&sortDesc=true
GET /api/v1/concerns?search=payment&page=0&pageSize=10
GET /api/v1/concerns?agingStatus=CRITICAL
```

---

### Agent Endpoints

| Method | Path | Agent | Description |
|---|---|---|---|
| POST | `/api/v1/concerns/{id}/intake` | AGT-002 | Run intake screening (blocking) |
| GET | `/api/v1/concerns/{id}/intake/stream` | AGT-002 | Stream intake screening (SSE) |
| POST | `/api/v1/concerns/{id}/orchestrate` | AGT-001 | Run orchestrator evaluation (blocking) |
| GET | `/api/v1/concerns/{id}/orchestrate/stream` | AGT-001 | Stream orchestrator (SSE) |
| POST | `/api/v1/concerns/{id}/rca` | AGT-003 | Run RCA (blocking) |
| GET | `/api/v1/concerns/{id}/rca/stream` | AGT-003 | Stream RCA (SSE) |
| POST | `/api/v1/concerns/{id}/impact` | AGT-004 | Run impact assessment (blocking) |
| GET | `/api/v1/concerns/{id}/impact/stream` | AGT-004 | Stream impact assessment (SSE) |
| POST | `/api/v1/concerns/{id}/run-intake-pipeline` | AGT-002 + AGT-001 | Intake → Orchestrate in one call |
| POST | `/api/v1/concerns/{id}/run-full-pipeline` | All 4 agents | Full Intake→Orch→RCA→Orch→Impact→Orch |
| GET | `/api/v1/agents` | — | List all agents with status and queue depth |
| GET | `/api/v1/agents/messages` | — | Recent inter-agent message log (`?limit=N`) |
| GET | `/api/v1/agents/messages/{concernId}` | — | Messages for a specific concern |

---

### Agent Status Values

| Status | Meaning |
|---|---|
| `ACTIVE` | Agent is implemented and ready |
| `CONFIGURED` | Agent is planned but not yet implemented |

Current active agents: AGT-001, AGT-002, AGT-003, AGT-004, AGT-009, AGT-011  
Configured (not yet implemented): AGT-005 (Remediation Planner), AGT-007 (Disposition), AGT-008 (Closure Review)

---

## Dashboard UI

The single-page dashboard (`src/main/resources/static/index.html`) is served at `http://localhost:8080`.

**Sections:**

| Section | Description |
|---|---|
| **KPI Cards** | Pending DCs, Pending Subtasks, Pending Actions, Closed DCs with SLA breach rate and avg cycle time |
| **Phase Distribution** | Horizontal bar chart — click a phase to filter the concerns grid |
| **AI Agents Panel** | Live agent status and message queue depths |
| **Data Concerns Grid** | Sortable, filterable, paginated table with phase/priority/aging badges |
| **Analyze Modal** | Phase-aware agent runner with real-time SSE streaming output |
| **Agent Message Log** | Recent inter-agent messages from the message bus |

**Phase-aware Analyze button:**

| Current Phase | Button Label | Agents Triggered |
|---|---|---|
| Intake | ▶ Analyze | AGT-002 (Intake) → AGT-001 (Orchestrator) |
| RCA | ▶ Run RCA | AGT-003 (RCA) → AGT-001 (Orchestrator) |
| Impact Assessment | ▶ Run Impact | AGT-004 (Impact) → AGT-001 (Orchestrator) |
| Other | ▶ Analyze | AGT-001 (Orchestrator) only |
| Closed | — | Disabled |

---

## Getting Started

### Prerequisites

- Java 21+ (JDK, not JRE)
- Maven 3.8+
- Anthropic API key (`sk-ant-...`)

### Run

```bash
# 1. Set environment variable
export ANTHROPIC_API_KEY=sk-ant-YOUR_KEY_HERE       # Linux / macOS
$env:ANTHROPIC_API_KEY = "sk-ant-YOUR_KEY_HERE"     # Windows PowerShell

# 2. Start the application
cd sampleagent
mvn spring-boot:run
```

### Windows with bundled JDK

```powershell
$env:ANTHROPIC_API_KEY = "sk-ant-YOUR_KEY_HERE"
$env:JAVA_HOME = "C:\Users\<you>\.jdks\openjdk-26.0.1"
$env:PATH = "$env:JAVA_HOME\bin;$env:PATH"
mvn spring-boot:run
```

App starts on **http://localhost:8080** — look for:
```
Started SampleagentApplication in X.XXX seconds
```

### Quick API test

```bash
# Dashboard metrics
curl http://localhost:8080/api/v1/dashboard/metrics

# List all concerns
curl http://localhost:8080/api/v1/concerns

# Run intake pipeline on concern 144328
curl -X POST http://localhost:8080/api/v1/concerns/144328/intake

# Run full pipeline
curl -X POST http://localhost:8080/api/v1/concerns/144328/run-full-pipeline
```

---

## Seeded Data

The application boots with **22 pre-seeded Data Concerns** across all phases:

| Phase | Count | Example Concerns |
|---|---|---|
| Intake | 8 | Customer PII in analytics logs (P1, 34d), Unauthorized mortgage data access (P1, 38d), GDPR retention breach (P1, 42d) |
| RCA | 8 | Payment gateway timeout inconsistency (P1, 45d), PCI-DSS cardholder data in S3 (P1, 61d), Cross-border SWIFT truncation (P1, 52d) |
| Impact Assessment | 1 | GL reconciliation failures impacting financial close (P2, 30d) |
| Remediation | 1 | 3.2M historical records missing audit timestamps (P1, 15d) |
| Disposition | 1 | EU customer data residency violation (P2, 7d) |
| Closure Review | 1 | Stale product catalog pricing rules (P3, 4d) |
| Closed | 2 | Unencrypted backup files, Duplicate payments ledger entries |

IDs start at `139847` and go up to `144500+`. Concern IDs match the format used in all API calls.

---

## Agent Message Bus

`AgentMessageBus` provides an in-memory pub/sub layer for inter-agent communication.

**Message types:**

| Type | Description |
|---|---|
| `PHASE_TRANSITION_REQUEST` | Specialist agent requesting Orchestrator approval to advance phase |
| `PHASE_TRANSITION_APPROVED` | Orchestrator approved the transition |
| `REVISION_REQUEST` | Orchestrator requesting specialist agent to revise output |
| `ESCALATION` | Concern escalated to human reviewer or executive |
| `ASSIGNMENT` | Concern assigned to a team or individual |
| `INFO` | General informational log entry |

Each agent has a named inbox (`AGT-001`, `AGT-002`, etc.). The bus maintains a full history of all messages queryable via `GET /api/v1/agents/messages`.
