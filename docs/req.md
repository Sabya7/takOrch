# Distributed Task Orchestrator — System Requirements

**Version:** 1.1  
**Status:** Design baseline  
**References:** Temporal, Cadence, Durable Execution, Event Sourcing

### How to use this document

- **Design & implementation:** Every significant design decision (API, schema, component) should trace to one or more requirement **IDs** (e.g. "OB-3", "WV-2").
- **Priorities:** P0 = must have for correct and operable v1; P1 = should have; P2 = nice to have.
- **Acceptance:** Use §8 Success Criteria and the requirement tables to define "done" for features.

---

## 1. Overview

### 1.1 Purpose

Build a **distributed task orchestrator** that runs long-running, stateful, fault-tolerant workflows. The system must guarantee **durable execution**: workflows make progress and eventually complete (or explicitly fail) despite process crashes, network partitions, and infrastructure outages.

### 1.2 Goals

- **Correctness:** Workflows execute effectively-once to completion with deterministic replay.
- **Durability:** No loss of workflow state or progress; recovery from any crash.
- **Scalability:** Horizontal scaling of all components; no single bottleneck.
- **Developer experience:** Workflows as code; minimal boilerplate for retries, timeouts, and idempotency.

### 1.3 Out of Scope (Initial)

- Multi-tenancy and full RBAC (can be added later).
- Cross-datacenter active-active (single region / single cluster first).
- Visual workflow designer / low-code (API and code-first only).

---

## 2. Core Design Principles

### 2.1 Durable Execution

- Workflow code is **replayed** from an **event history** to reconstruct state.
- No arbitrary time limit on workflow duration (seconds to years).
- Execution is **deterministic**: same history → same outcome; non-determinism (e.g. `currentTime()`, random) must go through the platform (signals, queries, timers).

### 2.2 Event Sourcing

- **Append-only event history** per workflow execution.
- State is derived by replaying events; no overwriting of history.
- Enables: full replay, audit, debugging, and time-travel reasoning.

### 2.3 Workflow as Code

- Workflows are written as normal functions (or equivalent DSL).
- The platform handles: task dispatch, retries, timeouts, idempotency boundaries, and persistence.

### 2.4 At-Least-Once Task Delivery, Effectively-Once Workflow Semantics

- **Activities/tasks** may be delivered more than once; activity implementations must be **idempotent** or use idempotency keys.
- **Workflow logic** runs in a deterministic replay model so that logical execution is effectively once.

---

## 3. Functional Requirements

### 3.1 Workflow Execution

| ID | Requirement | Priority |
|----|-------------|----------|
| WF-1 | Start a workflow by **Workflow Type** and **Workflow ID** (idempotent start: same ID + same input → no duplicate run). | P0 |
| WF-2 | Support **workflow input** (typed payload) and **workflow output** (result). | P0 |
| WF-3 | **Workflow ID** uniquely identifies an execution; optional **Run ID** for multiple runs of same logical workflow. | P0 |
| WF-4 | Support **synchronous** (start and wait for result) and **asynchronous** (start and return immediately) invocation. | P0 |
| WF-5 | Support **child workflows** (sub-workflows) with same semantics as root workflows. | P1 |
| WF-6 | Support **cancellation** of a workflow (cooperative or forceful). | P1 |
| WF-7 | **Workflow execution timeout**: Configurable maximum execution time per workflow (workflow run timeout). After timeout, workflow is marked failed/terminated; prevents runaway workflows. | P1 |
| WF-8 | **Sync start timeout**: When starting synchronously, configurable max wait for result; after timeout return a handle so client can query later. | P1 |
| WF-9 | **Workflow ID reuse policy**: When a workflow with the same ID already **completed**, define behavior: e.g. REJECT (fail start), ALLOW (new run, new Run ID), or ALLOW_IF_FAILED (reuse ID only if previous run failed/terminated). At most one **running** execution per Workflow ID. | P0 |

### 3.2 Activities / Tasks

| ID | Requirement | Priority |
|----|-------------|----------|
| AC-1 | Workflows **schedule activities** (units of work); activities run in **workers** outside the workflow engine. | P0 |
| AC-2 | Activity **input** and **output** are serializable payloads. | P0 |
| AC-3 | **Retry policy**: configurable (max attempts, backoff, non-retryable errors). | P0 |
| AC-4 | **Timeouts**: Start-To-Close (max activity duration), Schedule-To-Start (max wait in queue), optional Heartbeat. | P0 |
| AC-5 | **Activity heartbeat** for long-running activities (progress + “still alive”); timeout if no heartbeat. | P1 |
| AC-6 | Activities are **at-least-once**; activity code must be **idempotent** or use idempotency keys. | P0 |

### 3.3 Timers and Delays

| ID | Requirement | Priority |
|----|-------------|----------|
| TM-1 | **Durable timers**: workflow can “sleep” for a duration; timer is persisted and fires after process restart. | P0 |
| TM-2 | **Cron / schedule**: start workflows on a schedule (cron expression or interval). | P1 |

### 3.4 Signals and Queries

| ID | Requirement | Priority |
|----|-------------|----------|
| SQ-1 | **Signals**: external events delivered into a running workflow (e.g. “approval received”); workflow can wait on signals. | P0 |
| SQ-2 | **Queries**: read-only request for workflow state (no mutation); must be deterministic and safe during replay. | P1 |

### 3.5 Task Queues and Routing

| ID | Requirement | Priority |
|----|-------------|----------|
| TQ-1 | **Task queues** (names) route workflow tasks and activity tasks to workers. | P0 |
| TQ-2 | Workers **poll** for tasks from specified task queues (pull model). | P0 |
| TQ-3 | Task queues are **dynamic** (created on first use); no pre-registration required. | P1 |
| TQ-4 | Support **sticky** routing (optional: same worker for same workflow for performance). | P2 |
| TQ-5 | **Polling**: Matching Service must support **long polling** (hold connection until task available or timeout) and a **backoff strategy** when no task is returned (e.g. server hint or client backoff) to avoid worker starvation and over-polling. | P0 |

### 3.6 Event History and Replay

| ID | Requirement | Priority |
|----|-------------|----------|
| EV-1 | **Event history** is append-only per workflow run (WorkflowExecutionStarted, ActivityScheduled, ActivityCompleted, TimerFired, SignalReceived, etc.). | P0 |
| EV-2 | **Replay**: given history, workflow code is re-run; commands (schedule activity, start timer, etc.) are matched to history; new events appended only when workflow produces new commands. | P0 |
| EV-3 | **History limits**: configurable max events and/or size per workflow to prevent unbounded growth. | P1 |
| EV-4 | **Execution limits per workflow**: Max number of incomplete activities, timers, child workflows, or pending signals per run (e.g. cap at N thousand). Prevents bugs or abuse from creating unbounded pending work and protects persistence. | P1 |
| EV-5 | **History retention and archival**: Configurable retention for completed workflow history (e.g. keep N days in hot store). Optional **archival** (move old history to cold storage) for cost and compliance; archive must be restorable for replay if workflow is re-opened. | P1 |

### 3.7 Workflow Versioning (Determinism and Code Changes)

| ID | Requirement | Priority |
|----|-------------|----------|
| WV-1 | **Workflow code versioning**: SDK must support a way to declare or detect workflow (and activity) code version so that replay can match history produced by older deployments. | P0 |
| WV-2 | **Replay compatibility**: When replaying old history, the SDK must either (a) run the same logical version that produced that history, or (b) support explicit compatibility layers (e.g. versioned branches, deprecated paths) so that code changes do not cause non-determinism. | P0 |
| WV-3 | **Non-determinism handling**: If replay produces a different command sequence than history (e.g. after an incompatible code change), the platform must detect and fail the workflow task with a clear error (no silent corruption). | P0 |
| WV-4 | **Versioning strategy**: Document and support a concrete strategy (e.g. “version” annotation per workflow type, or build-id / worker identity) so that old workflows can keep being replayed by compatible workers. | P0 |

*Rationale: Changing workflow code without a versioning story is the main cause of replay failures in production; this is a P0 operational requirement.*

### 3.8 Data Serialization and Payloads

| ID | Requirement | Priority |
|----|-------------|----------|
| DS-1 | **Serialization format**: Mandate a well-defined format for workflow/activity inputs, outputs, and event payloads (e.g. Protobuf or JSON with a specified schema/versioning approach). Cross-service and long-term persistence depend on this. | P0 |
| DS-2 | **Schema evolution**: Define how payload schemas can evolve (e.g. additive-only, optional fields, or explicit versioned types) so that old events remain deserializable. | P1 |
| DS-3 | **Poison-pill payloads**: Define behavior when a payload cannot be deserialized (e.g. unknown type, corrupted bytes, or removed class). Options: fail the workflow/task with a retryable or non-retryable error, or move to a dead-letter path; must not silently corrupt state. | P0 |
| DS-4 | **Payload size limits**: Enforce maximum payload size for inputs, outputs, and history events to protect storage and network. | P1 |

### 3.9 Observability and Operations

| ID | Requirement | Priority |
|----|-------------|----------|
| OB-1 | **Workflow/activity lifecycle events** available for logging and metrics (started, completed, failed, retried, timed out). | P0 |
| OB-2 | **Search/List** workflows by Workflow ID, Type, status, time range. | P1 |
| OB-3 | **Visibility store**: Search and list must **not** be implemented by scanning raw event history (blob store). A dedicated **Visibility Store** (secondary index) is required—e.g. separate SQL tables or search index (Elasticsearch)—updated as workflows transition states, to keep list/search fast and scalable. | P0 |
| OB-4 | **Get history** for a workflow run (for debugging and audit). | P0 |
| OB-5 | **Metrics**: task queue depth, throughput, latency, error rates. | P1 |

### 3.10 Namespace and Isolation (Optional for v1)

| ID | Requirement | Priority |
|----|-------------|----------|
| NS-1 | **Namespace** (or equivalent): Logical isolation for workflow IDs, task queues, and visibility; same Workflow ID can exist in different namespaces. Enables multi-tenant or environment separation. | P1 |
| NS-2 | **Per-namespace configuration**: Retention, archival, and (if supported) rate limits can be configured per namespace. | P2 |

### 3.11 Rate Limiting and Protection

| ID | Requirement | Priority |
|----|-------------|----------|
| RL-1 | **Throttling**: Ability to limit request rate (e.g. starts, signals, completions per second) per namespace or per task queue to protect the cluster from overload and noisy neighbors. | P1 |
| RL-2 | **Backpressure**: When limits are exceeded, return a clear throttling error (e.g. 429 or resource-exhausted) so clients can back off; no silent drop or undefined behavior. | P1 |

---

## 4. Non-Functional Requirements

### 4.1 Consistency and Correctness

| ID | Requirement | Priority |
|----|-------------|----------|
| NF-1 | **Exactly-once** execution of workflow logic from the perspective of event history (deterministic replay). | P0 |
| NF-2 | **At-least-once** delivery of activity tasks; duplicate execution possible; activity design must be idempotent. | P0 |
| NF-3 | **No double-start** for same Workflow ID when idempotent start is requested with same parameters. | P0 |
| NF-4 | **Causal ordering** of events per workflow; no out-of-order commit of history. | P0 |

### 4.2 Durability and Availability

| ID | Requirement | Priority |
|----|-------------|----------|
| NF-5 | **Durable storage** for event history and timer/task state; no in-memory-only critical state. | P0 |
| NF-6 | **Recovery**: after full cluster restart, all workflows resume from last persisted state. | P0 |
| NF-7 | **Availability**: design for N-1 node failure; no single point of failure for critical path. | P0 |

### 4.3 Scalability and Performance

| ID | Requirement | Priority |
|----|-------------|----------|
| NF-8 | **Horizontal scaling**: add nodes to increase throughput; no hard single-node bottleneck. | P0 |
| NF-9 | **Sharding/partitioning**: workflow and task state partitioned (e.g. by Workflow ID) for parallelism. | P0 |
| NF-10 | **Task queue scalability**: multiple workers per queue; fair distribution of tasks. | P0 |
| NF-11 | **Latency**: sub-second to few-second latency for scheduling and dispatching tasks under normal load. | P1 |

### 4.4 Security (Minimum Viable)

| ID | Requirement | Priority |
|----|-------------|----------|
| NF-12 | **Authentication**: support for authenticated API access (e.g. API keys or tokens). | P1 |
| NF-13 | **Authorization**: optional namespaces or scopes to isolate workloads. | P1 |
| NF-14 | **Payload safety**: no requirement for encryption at rest in v1; document that sensitive data may be in history. | P2 |

### 4.5 Operational and Deployment

| ID | Requirement | Priority |
|----|-------------|----------|
| NF-15 | **Backward compatibility**: event schema and API versioning strategy to support upgrades; **workflow versioning** (WV-1–WV-4) is the primary mechanism for safe code deploys. | P1 |
| NF-16 | **Graceful shutdown**: workers drain in-flight tasks; servers drain requests. | P1 |
| NF-17 | **Partial availability**: Define acceptable degradation: e.g. if Visibility Store is unavailable, list/search may fail or return stale data, but starting workflows and making progress must remain available (no critical path dependency on visibility for execution). | P1 |

---

## 5. System Components (Logical)

### 5.1 API / Frontend

- **Role:** Accept client requests (start workflow, signal, query, describe, get history).
- **Properties:** Stateless; horizontally scalable; validates and routes to backend services.

### 5.2 Workflow / History Service

- **Role:** Maintain workflow identity, event history, and mutable state (timers, pending tasks).
- **Properties:** Sharded by workflow (e.g. by Workflow ID hash); each shard owns a subset of workflows; persists history and state to durable store.

### 5.3 Matching / Task Queue Service

- **Role:** Hold pending workflow and activity tasks per task queue; dispatch to workers on poll.
- **Properties:** Can be sharded by task queue; durable or highly available queue backing (DB or dedicated queue).
- **Polling behavior:** Support **long polling** (server holds the poll request until a task is available or a max wait time) to avoid workers starving or busy-looping. When no task is available, specify a **backoff strategy** (e.g. exponential backoff with cap, or server-advertised “retry after”) so workers do not over-poll and overload the service.

### 5.4 Worker (External)

- **Role:** Poll for workflow and activity tasks; execute workflow code (replay + new commands) and activity code; report results back.
- **Properties:** User-deployed; supports multiple task queues and concurrency limits.

### 5.5 Timer / Schedule Service

- **Role:** Persist and fire durable timers; integrate with History so that “timer fired” is appended to event history.
- **Properties:** Can be part of History Service or separate; must be durable and scalable.

### 5.6 Durable Store

- **Role:** Persist event history, workflow state, timers, and optionally task queue state.
- **Properties:** Must support append-only semantics and strong consistency for history; recommend DB with good write throughput and range queries.

### 5.7 Visibility Store (Secondary Index)

- **Role:** Index workflow executions for search/list by Workflow ID, Type, status, time range, and other attributes—**without** scanning raw event history.
- **Properties:** Populated as workflows are created and transition (started, completed, failed, etc.); can be SQL tables, Elasticsearch, or similar. Eventually consistent with history is acceptable; strong consistency for “list my workflows” is not required for v1.

---

## 6. Key Workflows (User Stories)

1. **Start workflow** → API creates execution and first history event → Matching enqueues workflow task → Worker picks up, runs workflow code, schedules activity → Matching enqueues activity task → Activity worker runs activity → Reports result → Workflow task re-run (replay + new event) → continues until workflow completes.
2. **Timer** → Workflow starts timer → Timer service persists and fires at deadline → “TimerFired” appended to history → Workflow task scheduled → Replay includes timer result; workflow continues.
3. **Signal** → Client sends signal → API/Matching delivers to History → “SignalReceived” appended → Workflow task scheduled → Replay includes signal; workflow unblocks and continues.
4. **Crash recovery** → Worker dies with in-flight task → Task becomes visible again (or re-queued) → Another worker picks up → Replays workflow from history; no duplicate side effects from workflow logic; activities may retry (idempotent).

---

## 7. Constraints and Assumptions

- **Language/SDK:** At least one first-class SDK (e.g. Java) with clear contracts for workflow and activity code, replay, and determinism.
- **Storage:** Assume a relational or document DB (or dedicated event store) with transactions or conditional writes for history append.
- **Network:** RPC (e.g. gRPC) between client ↔ server and server ↔ server; workers poll or long-poll for tasks.
- **Clocks:** Timer service uses a single time source (e.g. DB or coordinator); clock skew handled by design (e.g. “not before” semantics).

---

## 8. Success Criteria (Acceptance)

- **Crash recovery:** A workflow that schedules N activities and M timers completes correctly after killing the worker and server multiple times during execution.
- **Idempotent start:** Same Workflow ID started twice with same params (and REJECT-duplicate policy) does not create two runs.
- **Determinism:** Event history for a run is append-only and replay produces the same outcome as the original run.
- **Scalability:** Throughput scales linearly (within bounds) as workers and server nodes are added.
- **Versioning:** After a workflow code change, old in-flight workflows continue to complete using a compatible version or versioned path (WV-1–WV-4).
- **Poison pill:** When a payload fails to deserialize, the system exhibits defined behavior (fail task/workflow or dead-letter) and does not corrupt state (DS-3).
- **Visibility:** List/search uses the Visibility Store only; no full scan of event history (OB-3).
- **Polling:** Workers do not busy-loop; long polling or backoff is used when no task is available (TQ-5).

---

## 9. Glossary

| Term | Definition |
|------|------------|
| **Workflow** | A durable, stateful orchestration of activities and timers, defined in code and replayed from event history. |
| **Activity** | A single unit of work (e.g. call an API, write to DB) executed by a worker; at-least-once, must be idempotent. |
| **Event history** | Append-only log of events for one workflow run; source of truth for replay. |
| **Task queue** | Named queue used to route workflow and activity tasks to workers. |
| **Durable execution** | Execution that survives process/node failure by persisting state and replaying from history. |
| **Replay** | Re-running workflow code from the beginning, feeding existing history so that already-seen commands are not re-executed as side effects; new commands produce new events. |
| **Signal** | External event sent into a running workflow. |
| **Query** | Read-only request for workflow state. |
| **Visibility store** | Secondary index for listing/searching workflows by attributes; avoids scanning raw event history. |
| **Poison pill (payload)** | A payload that cannot be deserialized (unknown type, corrupted, or incompatible schema); requires defined failure/dead-letter behavior. |
| **Workflow version** | Identifier (e.g. build-id or annotation) that ties replay to a compatible code path so that code changes do not break determinism. |
| **Namespace** | Logical boundary for workflow IDs, task queues, and visibility; enables isolation and per-namespace config. |
| **Workflow ID reuse policy** | Rule for whether starting a workflow with an ID that already has a **completed** run is allowed (new run) or rejected. |

---

## 10. References

- [Temporal — Workflow engine principles](https://temporal.io/blog/workflow-engine-principles)
- [Temporal — Workflow execution & events](https://docs.temporal.io/workflow-execution)
- [Temporal — Task queues](https://docs.temporal.io/task-queue)
- [Event Sourcing (Martin Fowler)](https://martinfowler.com/eaaDev/EventSourcing.html)
- [Cadence vs Temporal](https://temporal.io/temporal-versus/cadence) (context and lineage)

---

## 11. Document history

| Version | Change |
|---------|--------|
| 1.0 | Initial requirements: durable execution, event sourcing, workflows, activities, timers, signals, versioning, visibility, serialization, polling. |
| 1.1 | WF-7/8 (workflow and sync timeouts), WF-9 (reuse policy), EV-4/5 (execution limits, retention/archival), NS-1/2 (namespace), RL-1/2 (rate limiting), NF-17 (partial availability), "How to use", expanded success criteria, glossary and constraints. |

---

*This document is the single source of truth for the distributed task orchestrator design. Implementation decisions (APIs, schemas, tech stack) should trace back to these requirements.*
