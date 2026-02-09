# Distributed Task Orchestrator — High-Level Design (HLD)

**Version:** 1.0  
**Status:** Design baseline  
**Traceability:** [req.md](req.md) — every design decision below traces to one or more requirement IDs.

---

## 1. Document control and traceability

| Section | Purpose | Key req refs |
|--------|---------|--------------|
| §2 System context | Boundaries, actors, external systems | Overview, goals |
| §3 Architecture overview | Principles, diagram, key decisions | NF-* (scalability, availability, durability) |
| §4 Component view | Services, responsibilities, interfaces | req §5 (logical components) |
| §5 Data model | Execution, events, tasks, visibility, timers | EV-*, WF-*, AC-*, DS-* |
| §6 Key flows | Start, activity, timer, signal, crash recovery | req §6 (user stories) |
| §7 Deployment view | Topology, scaling, storage, **shard handoff (§7.5)**, **clock skew (§7.6)** | NF-8, NF-9, NF-6, NF-7, TM-1 |
| §8 Cross-cutting | Security, observability, failure modes, versioning | NF-12/13, OB-*, RL-*, WV-* |

---

## 2. System context

### 2.1 Context diagram (C4 Level 1)

```
                    ┌─────────────────────────────────────────────────────────────┐
                    │                    EXTERNAL ACTORS                           │
                    │  ┌─────────────┐  ┌─────────────┐  ┌─────────────────────┐  │
                    │  │   Client    │  │   Worker    │  │  Operator / SRE      │  │
                    │  │  (start,    │  │  (poll,     │  │  (list, search,      │  │
                    │  │   signal,   │  │   execute   │  │   get history,       │  │
                    │  │   query)    │  │   tasks)    │  │   metrics)           │  │
                    │  └──────┬──────┘  └──────┬──────┘  └──────────┬──────────┘  │
                    └─────────┼────────────────┼───────────────────┼─────────────┘
                              │                │                   │
                              ▼                ▼                   ▼
┌─────────────────────────────────────────────────────────────────────────────────────┐
│                    DISTRIBUTED TASK ORCHESTRATOR (SYSTEM)                           │
│  ┌──────────────┐  ┌──────────────┐  ┌──────────────┐  ┌──────────────────────┐   │
│  │   Frontend   │  │   History    │  │   Matching   │  │  Visibility (index)  │   │
│  │   (API)      │──│   (sharded)  │──│   (queues)   │  │  (list/search)       │   │
│  └──────┬───────┘  └──────┬───────┘  └──────┬───────┘  └──────────┬───────────┘   │
│         │                 │                 │                     │                │
│         └─────────────────┴─────────────────┴─────────────────────┘                │
│                                      │                                              │
│                              ┌───────▼───────┐  ┌─────────────────┐               │
│                              │ Durable Store │  │ Timer/Schedule   │               │
│                              │ (history,     │  │ (durable timers) │               │
│                              │  state)       │  └─────────────────┘               │
│                              └───────────────┘                                     │
└─────────────────────────────────────────────────────────────────────────────────────┘
                                      │
                    ┌─────────────────┼─────────────────┐
                    ▼                 ▼                 ▼
             ┌────────────┐   ┌────────────┐   ┌────────────┐
             │  Primary   │   │  Visibility │   │  (Optional) │
             │  DB /      │   │  Store      │   │  Archival   │
             │  Event     │   │  (SQL /     │   │  (cold)     │
             │  Store     │   │  ES)        │   │             │
             └────────────┘   └────────────┘   └────────────┘
```

### 2.2 Actors

| Actor | Description | Main interactions |
|-------|-------------|-------------------|
| **Client** | Application or service that starts workflows, sends signals, and issues queries. | Start workflow (sync/async), Signal, Query, Get result, Describe execution. *Req: WF-1–WF-4, SQ-1, SQ-2.* |
| **Worker** | User-deployed process that polls for workflow and activity tasks and executes them. | Poll (long poll) workflow/activity task queues, Complete/Fail/Cancel activity, Respond to workflow tasks. *Req: TQ-2, TQ-5, AC-1, WV-1–WV-4.* |
| **Operator / SRE** | Human or tooling that operates the cluster and debugs workflows. | List/Search workflows, Get history, Metrics, (future: archival/retention). *Req: OB-2, OB-3, OB-4, OB-5.* |

### 2.3 External systems

| System | Role | Requirement |
|--------|------|-------------|
| **Primary durable store** | Persist event history, workflow mutable state, timer state; source of truth for replay. | NF-5, NF-6, EV-1, EV-2 |
| **Visibility store** | Secondary index for list/search; not on critical path for execution. | OB-3, NF-17 |
| **Optional archival store** | Cold storage for old history; restorable for replay. | EV-5 |

---

## 3. Architecture overview

### 3.1 Design principles (from req.md §2)

1. **Durable execution:** Workflow progress is persisted in event history; replay recovers state after any failure. *Req: 2.1, EV-1, EV-2.*
2. **Event sourcing:** Append-only history per run; no overwrites. *Req: 2.2, EV-1, NF-4.*
3. **Workflow as code:** Orchestration logic in application code; platform handles dispatch, retries, timeouts. *Req: 2.3.*
4. **At-least-once tasks, effectively-once workflow:** Activities may be retried; workflow logic is deterministic replay. *Req: 2.4, NF-1, NF-2.*

### 3.2 High-level architecture (logical)

```
                    ┌─────────────────────────────────────────────────────────┐
                    │                      FRONTEND                           │
                    │  • Auth (NF-12)  • Rate limit (RL-1, RL-2)  • Routing   │
                    │  • Start / Signal / Query / GetHistory / Describe       │
                    └───────────────────────────┬─────────────────────────────┘
                                                │
         ┌─────────────────────────────────────┼─────────────────────────────────────┐
         │                                     │                                     │
         ▼                                     ▼                                     ▼
┌─────────────────────┐             ┌─────────────────────┐             ┌─────────────────────┐
│ HISTORY (sharded)   │             │ MATCHING (sharded)  │             │ VISIBILITY          │
│ • Shard = f(NS, WID)│             │ • Task queues       │             │ • Async/dual-write  │
│ • Append history    │◄───────────►│ • Long poll (TQ-5)  │             │   from History      │
│ • Mutable state     │             │ • Workflow +        │             │ • List / Search      │
│ • Timer integration │             │   Activity tasks   │             │   (OB-3)            │
└──────────┬──────────┘             └──────────┬──────────┘             └─────────────────────┘
           │                                   │
           │     ┌─────────────────────────────┘
           ▼     ▼
┌─────────────────────┐             ┌─────────────────────┐
│ DURABLE STORE       │             │ TIMER / SCHEDULE    │
│ • Execution tables  │             │ • Persist timer     │
│ • History (append)  │             │ • Fire → History     │
│ • Timer state       │             │   (TimerFired)      │
└─────────────────────┘             └─────────────────────┘
```

### 3.3 Key architectural decisions

| Decision | Rationale | Req |
|----------|-----------|-----|
| **Pull-based task dispatch** | Workers poll (long poll) for tasks; server controls rate and backpressure. Avoids push fan-out and keeps worker identity explicit. | TQ-2, TQ-5 |
| **History sharded by workflow** | Workflow ID (and namespace) hashed to shard; all operations for one workflow are serialized per shard. Enables horizontal scale and causal ordering per workflow. | NF-9, NF-4 |
| **Visibility as secondary store** | List/search never scan event history; dedicated index updated on state transitions. Execution path does not depend on visibility. | OB-3, NF-17 |
| **Timers inside History domain** | Timer state and “timer fired” events are owned by History (or a dedicated timer component that writes through History). Ensures exactly-once timer semantics and replay consistency. | TM-1, EV-1 |
| **Single writer per workflow** | Only the History shard that owns a workflow appends to its history and updates mutable state. Eliminates write conflicts. | NF-4, EV-1 |
| **Payload format mandated** | All cross-service and persisted payloads use a single serialization contract (e.g. Protobuf or versioned JSON). Enables long-term replay and poison-pill handling. | DS-1, DS-3 |
| **Shard handoff and timer safety** | Timer state lives only in the durable store; current shard owner reads and fires from DB. Handoff: drain → release timer processing → atomic ownership transfer → new owner loads and fires. No missed and no double timer fire (§7.5). | NF-6, NF-7, TM-1 |
| **Single authoritative clock** | All "is it time to fire?" and timeout decisions use one source (recommended: DB `CURRENT_TIMESTAMP`). Prevents clock skew across History hosts (§7.6). | TM-1, AC-4, WF-7 |

---

## 4. Component view

### 4.1 Frontend (API Gateway)

| Aspect | Design |
|--------|--------|
| **Role** | Single entry for clients and workers; validate, auth, rate-limit, route. |
| **Responsibilities** | StartWorkflow, SignalWorkflow, QueryWorkflow, GetWorkflowHistory, DescribeExecution, PollWorkflowTaskQueue, PollActivityTaskQueue, RespondWorkflowTaskCompleted, RespondActivityTaskCompleted/Failed/Canceled. *Req: WF-1–WF-4, SQ-1, SQ-2, TQ-2, OB-4.* |
| **Scaling** | Stateless; scale horizontally. No sharding. |
| **Interfaces** | gRPC (recommended) or HTTP/JSON; idempotency keys for Start where needed (WF-9). |
| **Rate limiting** | Per-namespace or per-task-queue limits; return 429 / resource_exhausted when exceeded (RL-1, RL-2). |

### 4.2 History Service

| Aspect | Design |
|--------|--------|
| **Role** | Source of truth for workflow identity, event history, and mutable state (pending timers, pending activities). |
| **Sharding** | ShardId = hash(Namespace, WorkflowId) % num_shards. num_shards fixed at cluster init (NF-9). Each shard is owned by one History host (via membership). |
| **Responsibilities** | Create execution (respect WF-9 reuse policy); append events; maintain mutable state; enqueue workflow tasks to Matching; integrate timer fire (append TimerFired, enqueue workflow task); apply signals/queries; enforce EV-3/EV-4 limits. |
| **Persistence** | Execution table (mutable state, workflow status); History table (append-only events per run). Optional: timer table or timer store. All durable (NF-5). |
| **Interfaces** | Internal RPC from Frontend and Matching: e.g. StartWorkflowExecution, AppendHistoryEvents, RecordWorkflowTaskStarted, CompleteWorkflowTask, ScheduleActivityTask, RecordActivityTaskCompleted, etc. |
| **Timer integration** | Either: (a) History hosts timer queues and fires timers by appending TimerFired and enqueueing workflow task, or (b) separate Timer Service that calls History to append and enqueue. Timer state must be durable and replayed on restart (TM-1). **Timer state lives in DB only** so shard handoff never loses a timer (§7.5); **fire-time comparison uses authoritative clock** (e.g. DB time) to avoid skew (§7.6). |

### 4.3 Matching Service (Task Queues)

| Aspect | Design |
|--------|--------|
| **Role** | Hold pending workflow and activity tasks per task queue; dispatch to workers on poll. |
| **Sharding** | By task queue name (and optionally namespace). Enables parallel queues. |
| **Responsibilities** | AddTask (workflow or activity); PollWorkflowTaskQueue / PollActivityTaskQueue with **long polling** (hold request until task or timeout, e.g. 20–60 s); return task or empty with optional **RetryAfter** / backoff hint (TQ-5). |
| **Persistence** | Task queue state can be in DB (e.g. table per queue or blob) or in-memory with replication; at least one durable backing so tasks survive process restart. |
| **Fairness** | One task per poll (or bounded batch); round-robin or FIFO per queue so workers do not starve (NF-10). |

### 4.4 Visibility (secondary index)

| Aspect | Design |
|--------|--------|
| **Role** | Index workflow executions for list/search by WorkflowId, WorkflowType, Status, StartTime, CloseTime, etc. (OB-2, OB-3). |
| **Population** | **Async write** from History (or Frontend after History confirms): on execution created, updated, closed, write/update row or document in Visibility Store. Eventually consistent with history is acceptable (NF-17). |
| **Storage** | SQL table(s) or Elasticsearch. Schema: namespace, workflow_id, run_id, workflow_type, status, start_time, close_time, history_length, memo, search_attrs. |
| **APIs** | ListWorkflowExecutions, ListOpenWorkflowExecutions, ListClosedWorkflowExecutions, ScanWorkflowExecutions (if ES). Frontend reads from Visibility for these; never scans event history. |

### 4.5 Timer / Schedule Service

| Aspect | Design |
|--------|--------|
| **Role** | Persist durable timers; at scheduled time, cause “TimerFired” to be appended to workflow history and a workflow task to be enqueued (TM-1). |
| **Options** | (A) **Embedded in History:** each History host manages timers for its shards; timer table keyed by (shard, workflow, timer_id). (B) **Dedicated service:** timer service holds timer store and calls History RPC to append event and enqueue task. |
| **Cron (TM-2)** | Recurring schedules can be implemented as a workflow that self-starts on a timer, or a separate scheduler that calls StartWorkflow at cron times. |

### 4.6 Worker (external)

| Aspect | Design |
|--------|--------|
| **Role** | User-deployed; polls Matching for workflow and activity tasks; runs workflow code (replay + new commands) and activity code; reports results back to Frontend/History. |
| **Workflow task** | Poll → get task with history + previous events → **replay** workflow code with SDK → compare commands to history (WV-3: fail on non-determinism) → if new commands, RespondWorkflowTaskCompleted with commands → History appends events and may enqueue activity tasks. |
| **Activity task** | Poll → execute activity → RespondActivityTaskCompleted with result, or Failed/Canceled. Idempotent design (AC-6); heartbeat optional (AC-5). |
| **Versioning** | Worker advertises **build ID** or **version**; Matching/History can route workflow tasks to workers that have the required version for that execution (WV-1, WV-4). |

### 4.7 Durable store (primary)

| Aspect | Design |
|--------|--------|
| **Role** | Persist execution state, event history, and (if applicable) timer and task queue state. |
| **Requirements** | Append-only history with strong consistency per shard; transactions or conditional writes for “append event and update mutable state” (NF-4, NF-5). |
| **Suggested** | PostgreSQL, MySQL, or Cassandra-style store with good write throughput and range reads for history. |

---

## 5. Data model

### 5.1 Identifiers

| Concept | Format | Uniqueness | Req |
|---------|--------|------------|-----|
| **Namespace** | String (e.g. `default`, `production`) | Cluster-wide | NS-1 |
| **WorkflowId** | String (user-provided) | Unique per namespace when running; reuse policy for completed (WF-9) | WF-3 |
| **RunId** | UUID (system-generated) | Unique per execution | WF-3 |
| **WorkflowType** | String | Logical name of workflow | WF-1 |
| **TaskQueue** | String | Logical queue name | TQ-1 |
| **ActivityId** | String (often ordinal or user-defined) | Unique within a workflow run | AC-1 |
| **TimerId** | String | Unique within a workflow run | TM-1 |
| **ShardId** | Integer | 0 .. numHistoryShards-1; ShardId = hash(namespace, workflowId) % numHistoryShards | NF-9 |

### 5.2 Workflow execution (mutable state)

Stored per (Namespace, WorkflowId, RunId) in the History shard that owns it.

| Field | Description |
|-------|-------------|
| Namespace, WorkflowId, RunId, WorkflowType, TaskQueue | Identity |
| Status | RUNNING, COMPLETED, FAILED, CANCELED, TERMINATED, TIMED_OUT |
| StartTime, ExecutionTimeout (WF-7), CloseTime | Lifecycle |
| LastProcessedEventId | For idempotent appends and replay |
| Pending activities, pending timers, pending child workflows | Mutable bookkeeping (bounded by EV-4) |
| History length / size | For EV-3 limits |

### 5.3 Event history (append-only)

Each run has one logical **event stream**. Events are appended in order; never modified or deleted (until archival).

**Core event types (minimal set for HLD):**

| Event type | When | Key attributes |
|------------|------|-----------------|
| WorkflowExecutionStarted | Start | Input, WorkflowType, TaskQueue, ExecutionTimeout, RunId |
| WorkflowExecutionCompleted | Success | Result |
| WorkflowExecutionFailed | Failure | Failure info |
| WorkflowExecutionCanceled / Terminated / TimedOut | End states | |
| WorkflowTaskScheduled | Need workflow decision | |
| WorkflowTaskStarted | Worker picked up | |
| WorkflowTaskCompleted | Worker reported commands | Commands (ScheduleActivity, StartTimer, etc.) |
| WorkflowTaskFailed / TimedOut | Retry or fail | |
| ActivityTaskScheduled | Activity enqueued | ActivityId, ActivityType, Input, Timeouts |
| ActivityTaskStarted | Worker started | |
| ActivityTaskCompleted | Success | Result |
| ActivityTaskFailed / TimedOut / Canceled | Terminal | |
| TimerStarted | Durable timer created | TimerId, FireTime |
| TimerFired | Timer fired | TimerId |
| TimerCanceled | Canceled | |
| SignalExternalWorkflowInitiated / SignalReceived | Signal | Payload |
| ChildWorkflowInitiated / ChildWorkflowStarted / ... | Child | (P1) |

*Req: EV-1, EV-2; limits EV-3, EV-4.*

### 5.4 Commands (workflow → server)

Produced by workflow code during execution; applied by server to append events and update state.

| Command | Effect |
|---------|--------|
| ScheduleActivityTask | Append ActivityTaskScheduled; enqueue activity task to Matching |
| StartTimer | Persist timer; append TimerStarted |
| CancelTimer | Cancel timer; append TimerCanceled |
| CompleteWorkflowExecution | Append WorkflowExecutionCompleted; close execution; update Visibility |
| FailWorkflowExecution | Append WorkflowExecutionFailed; close; update Visibility |
| SignalExternalWorkflow / CancelWorkflow | (P1) |
| StartChildWorkflow | (P1) |

### 5.5 Task (workflow task / activity task)

**Workflow task:** Payload to worker: Namespace, WorkflowId, RunId, previous events (or event IDs + blob), previous started event ID, task queue. Worker replays and returns **commands**.

**Activity task:** Payload: Namespace, WorkflowId, RunId, ActivityId, ActivityType, Input, Timeouts, Attempt. Worker returns result or failure.

*Req: AC-1, AC-2, TQ-1.*

### 5.6 Visibility record

| Field | Description |
|-------|-------------|
| Namespace, WorkflowId, RunId, WorkflowType | Identity |
| Status, StartTime, CloseTime | For list/filter |
| HistoryLength, Memo, SearchAttributes | Optional (P2) |

*Req: OB-3.*

### 5.7 Serialization and poison pills

- **Format:** Protobuf (recommended) or versioned JSON for all payloads and event attributes (DS-1).
- **Schema evolution:** Additive-only or explicit version tags (DS-2).
- **Poison pill:** On deserialization failure (worker or server), fail the task or workflow with a **non-retryable** error and record in history (DS-3). Optionally move execution to a “dead letter” state for operator inspection.

---

## 6. Key flows

### 6.1 Start workflow

**Async:** Client sends StartWorkflow; server creates execution and returns RunId immediately.

**Sync (WF-8):** Client sends StartWorkflow with “wait for result”; server creates execution and either (a) blocks until workflow completes and returns result, or (b) after a configurable timeout returns a handle (RunId) so client can query/describe later.

```
Client                Frontend              History (shard)        Matching              Visibility
  │                       │                        │                     │                     │
  │ StartWorkflow         │                        │                     │                     │
  │ (NS, WID, Type,       │                        │                     │                     │
  │  Input, ReusePolicy)  │                        │                     │                     │
  │──────────────────────►│                        │                     │                     │
  │                       │ StartWorkflowExecution │                     │                     │
  │                       │───────────────────────►│                     │                     │
  │                       │                        │ Create execution   │                     │
  │                       │                        │ (check WF-9)       │                     │
  │                       │                        │ Append Started     │                     │
  │                       │                        │ AddWorkflowTask    │                     │
  │                       │                        │────────────────────┼────────────────────►│
  │                       │                        │                    │ (enqueue)           │
  │                       │                        │ WriteVisibility    │                     │
  │                       │                        │─────────────────────────────────────────►│
  │                       │◄───────────────────────│                     │                     │
  │ RunId                 │                        │                     │                     │
  │◄──────────────────────│                        │                     │                     │
```

### 6.2 Workflow task: poll → replay → complete (activity scheduled)

```
Worker                Matching              History (shard)        (DB)
  │                       │                        │                  │
  │ PollWorkflowTask      │                        │                  │
  │ (TaskQueue, long poll) │                        │                  │
  │──────────────────────►│                        │                  │
  │                       │ (wait for task)        │                  │
  │                       │◄───────────────────────│ (deliver task)   │
  │ WorkflowTask          │                        │                  │
  │ (history, prev events) │                        │                  │
  │◄──────────────────────│                        │                  │
  │                        │                        │                  │
  │ REPLAY: run workflow  │                        │                  │
  │ code; match commands  │                        │                  │
  │ to history (WV-3);    │                        │                  │
  │ produce new commands  │                        │                  │
  │ (e.g. ScheduleActivity)                        │                  │
  │                        │                        │                  │
  │ RespondWorkflowTask   │                        │                  │
  │ Completed (commands)   │                        │                  │
  │──────────────────────►│──────────────────────►│                  │
  │                        │                        │ Append events     │
  │                        │                        │ (ActivitySched.) │
  │                        │                        │ Update state     │
  │                        │                        │ AddActivityTask  │
  │                        │                        │─────────────────►│ (persist)
  │                        │                        │                  │
  │                        │                        │ Enqueue activity │
  │                        │                        │ task to Matching │
  │                        │                        │ Update Visibility│
```

### 6.3 Activity task: poll → execute → complete

```
Worker                Matching              History (shard)
  │                       │                        │
  │ PollActivityTask      │                        │
  │──────────────────────►│                        │
  │ ActivityTask          │                        │
  │ (Input, ActivityId,   │                        │
  │  Timeouts, Attempt)   │                        │
  │◄──────────────────────│                        │
  │ Execute activity      │                        │
  │ (idempotent; AC-6)    │                        │
  │ RespondActivityTask   │                        │
  │ Completed(Result)      │                        │
  │──────────────────────►│──────────────────────►│ Append ActivityCompleted
  │                        │                        │ Enqueue workflow task
```

### 6.4 Timer: start → fire

```
(Workflow task produces StartTimer command)
History (shard)        Timer store / Timer service
  │                        │
  │ Append TimerStarted    │
  │ Persist timer          │
  │ (timer_id, fire_time)  │
  │───────────────────────►│
  │                        │ ... at fire_time ...
  │                        │ Notify History: fire(timer_id)
  │ Append TimerFired      │
  │◄───────────────────────│
  │ Enqueue workflow task  │
```

### 6.5 Signal

```
Client                Frontend              History (shard)        Matching
  │                       │                        │                     │
  │ SignalWorkflow        │                        │                     │
  │ (NS, WID, RunId,      │                        │                     │
  │  SignalName, Payload) │                        │                     │
  │──────────────────────►│───────────────────────►│                     │
  │                        │                        │ Append SignalReceived
  │                        │                        │ Enqueue workflow task
  │                        │                        │────────────────────►│
  │                        │                        │                     │
  │                        │◄───────────────────────│                     │
  │ OK                    │                        │                     │
  │◄──────────────────────│                        │                     │
```

### 6.6 Crash recovery (worker or server)

- **Worker dies mid–workflow task:** Task not completed; Matching (or History) makes task visible again (e.g. heartbeat timeout or lease expiry). Another worker polls, gets same task, **replays** from history; replay produces same commands → no duplicate side effects (NF-1). Activity tasks already sent may be retried (at-least-once; AC-6).
- **Worker dies mid-activity:** Activity task not completed; History (or timer) will time out (Start-To-Close); task re-queued; another worker runs activity (idempotent).
- **History/Matching host dies:** Membership detects; another host owns shard (or queue) and serves from durable store (NF-6, NF-7).

---

## 7. Deployment view

### 7.1 Topology

```
                    ┌─────────────────────────────────────────────────────────┐
                    │                    Load balancer                         │
                    └───────────────────────────┬─────────────────────────────┘
                                                │
         ┌──────────────────────────────────────┼──────────────────────────────────────┐
         │                  │                   │                   │                    │
         ▼                  ▼                   ▼                   ▼                    ▼
    ┌─────────┐       ┌─────────┐         ┌─────────┐         ┌─────────┐         ┌─────────┐
    │Frontend │       │Frontend │         │Frontend │   ...    │History  │         │Matching │
    │  #1     │       │  #2     │         │  #N     │           │ (shards)│         │(queues) │
    └─────────┘       └─────────┘         └─────────┘         └────┬────┘         └────┬────┘
         │                  │                   │                   │                   │
         └──────────────────┴───────────────────┘                   │                   │
                                    │                              │                   │
                                    ▼                              ▼                   ▼
                    ┌─────────────────────────────────────────────────────────────────────┐
                    │  Primary DB (executions, history, timers)  │  Visibility store       │
                    └─────────────────────────────────────────────────────────────────────┘
```

- **Frontend:** Stateless; replicate behind LB. Scale by adding instances.
- **History:** Each instance owns a subset of shards (e.g. via consistent hash + membership). Scale by adding instances; shard count fixed (NF-9).
- **Matching:** Each instance owns a subset of task queues. Scale by adding instances.
- **Workers:** User-deployed; register with task queues; scale independently.

### 7.2 Scaling and capacity

| Component | Scale unit | Limit / consideration |
|------------|------------|------------------------|
| Frontend | Request rate | Stateless; add nodes. Rate limit per NS (RL-1). |
| History | Shard throughput | Each shard is single-writer; throughput ≈ DB write latency. Increase num_shards at init for more parallelism (EV-3, EV-4 caps per workflow). |
| Matching | Task queue | Per-queue throughput; long polling reduces empty polls (TQ-5). |
| Visibility | Write rate from History | Async; can lag under load (NF-17). |
| Workers | Task consumption | Concurrency per worker; add workers for throughput (NF-10). |

### 7.3 Storage layout (conceptual)

- **Primary store:**  
  - **Executions:** (Namespace, WorkflowId, RunId) → mutable state blob/columns.  
  - **History:** (Namespace, WorkflowId, RunId) → ordered list of events (append-only).  
  - **Timers:** (ShardId, FireTime, TimerId?) for timer service.  
  - **Task queues:** (Namespace, TaskQueue) → list of task descriptors (or equivalent).
- **Visibility store:** Table or index: (Namespace, WorkflowId, RunId, Status, StartTime, ...) for list/filter.

### 7.4 Failure modes and partial availability

| Failure | Behavior | Req |
|---------|----------|-----|
| Visibility store down | List/Search fail or stale; Start and execution continue | NF-17 |
| One History host down | Shards reowned by other hosts; recovery from DB | NF-6, NF-7 |
| Primary DB partition | Writes for affected shards fail; retry; no silent corruption | NF-5 |
| Matching overload | Long poll backs off; return RetryAfter; clients throttle | TQ-5, RL-2 |
| Worker crash | Task re-queued; replay on new worker; activities retried | NF-1, NF-2 |

### 7.5 Shard rebalancing and handoff protocol

When a History shard moves from **Host A** to **Host B** (scale-down, failure, or explicit rebalance), the system must guarantee: **no missed timer fire**, **no double-processing**, and **no lost in-flight progress**. This is the ultimate test of reliability for a distributed orchestrator.

**Principles:**

1. **Timer state is always in the durable store.** Timers are stored in the primary DB (e.g. `timer_tasks`: ShardId, WorkflowId, RunId, TimerId, FireTime, Status). No host holds "in-memory only" timer state for firing; the **current shard owner** reads due timers from the DB and fires them (append TimerFired, enqueue workflow task). Thus, when ownership moves, no timer is "lost" with Host A—they remain in the DB for B to process.

2. **Handoff sequence (Host A → Host B):**
   - **Drain (A):** Host A stops accepting **new** RPCs for the shard (Frontend/Matching route away once membership is updated, or A rejects new work for that shard). A completes all **in-flight** writes for the shard (finish any append-history / update-mutable-state in progress).
   - **Release timers (A):** A stops polling/processing the timer queue for this shard. Any timer A was about to fire is either already persisted as "fired" or remains in the DB as "pending"; A does not fire any new timers after this point.
   - **Ownership transfer:** Membership store is updated atomically so that **ShardId → Host B** (e.g. etcd compare-and-swap or lease release by A and acquire by B). Until this point, B must not accept work for the shard.
   - **Acquire (B):** B loads shard state from DB (if any in-memory cache), starts processing the shard, and **polls the timer table** for this shard. Any timer with `FireTime <= authoritative_clock()` is fired by B (see §8.6). No timer in the handoff window is missed because only one host is owner at a time and all timer state is in the DB.

3. **In-flight workflow tasks:** Tasks already delivered to workers for this shard may still complete (RespondWorkflowTaskCompleted) back to A or to the router. Either: (a) A remains reachable briefly to accept these responses and append to history (then releases shard), or (b) responses are routed by shard ID to the **current** owner (B); B accepts and appends. (b) requires that after ownership flip, Frontend/Matching route completion RPCs to B. Prefer (b) so A can release quickly.

4. **Failure of A mid-handoff:** If A dies before releasing, B (or any new owner) acquires the shard via membership (e.g. A’s lease expires). B loads from DB; any in-flight task that A had not persisted will be retried (worker timeout / task reappears). No double-fire of timers because timer state is in DB and B fires each timer once (idempotent fire: append TimerFired only if not already present).

**Summary:** Shard handoff is safe because (i) timer and execution state are in the DB, (ii) only the current owner processes a shard, (iii) ownership is transferred atomically in membership, and (iv) the new owner drives all timer fires from DB using an authoritative clock (§8.6).

*Req: NF-5, NF-6, NF-7, TM-1.*

### 7.6 Clock skew mitigation (timer and timeout semantics)

Timers and timeouts (activity Start-To-Close, Schedule-To-Start, workflow execution timeout) are central to correctness. Using **host-local wall clock** for "is this timer due?" or "is this task timed out?" causes **clock skew** between History hosts: same timer might fire early on one host and late on another, or not at all after a handoff.

**Design: single authoritative clock for all "time" decisions.**

- **Recommended: primary DB as time authority.** When deciding "which timers are due?", the History service (or Timer service) issues a query such as:  
  `SELECT * FROM timer_tasks WHERE shard_id = ? AND status = 'pending' AND fire_time <= CURRENT_TIMESTAMP`  
  (or the DB’s equivalent: `NOW()`, `CURRENT_TIMESTAMP`). The **DB’s clock** defines "current time." All History hosts (and any dedicated timer processor) use this same source when evaluating fire_time, so there is no skew between hosts.
- **Activity/timeout evaluation:** Store `scheduled_at` (or equivalent) and timeout duration in the DB. "Is this activity timed out?" is computed as `CURRENT_TIMESTAMP >= scheduled_at + timeout` in a query or in a single read of DB time plus comparison. Avoid using the History host’s local clock for this comparison.
- **Optional: dedicated time service.** If the DB cannot be used (e.g. DB in a different region), a single **time service** can expose "current time" and all components use it for due/timestamp comparisons. Single source eliminates skew.

**Consequences:** Timer fires and timeout behavior are consistent across handoffs and across hosts; no early or late fires due to skew; no "timer never fired" because the new host’s clock is behind. This is the chef’s kiss of distributed timer design.

*Req: TM-1, AC-4, WF-7; req.md Constraints (clocks).*

---

## 8. Cross-cutting concerns

### 8.1 Security

- **Authentication (NF-12):** Frontend validates API key or token (e.g. mTLS or Bearer); reject unauthenticated requests.
- **Authorization (NF-13):** Optional namespace-based or role-based scope so that a token can only access certain namespaces or operations.

### 8.2 Observability

- **Lifecycle events (OB-1):** Log and emit metrics for workflow/activity start, complete, fail, retry, timeout. Use structured logging and a metrics backend (e.g. counters, histograms for latency).
- **Metrics (OB-5):** Task queue depth, schedule-to-start latency, workflow/activity throughput, error rates per namespace/task queue. Expose via Prometheus or equivalent.
- **Tracing:** Optional: trace ID across Frontend → History → Matching and worker; propagate in RPC headers.

### 8.3 Workflow versioning in the architecture

- **Build ID / version (WV-1, WV-4):** Worker registers with TaskQueue and **version** (e.g. build ID). When scheduling a workflow task, History (or Matching) can attach “required version” from execution’s first event or config; Matching returns tasks only to workers that advertise that version (or compatible).
- **Replay (WV-2, WV-3):** Worker receives history; SDK replays workflow code; compares generated commands to history. If mismatch (non-determinism), worker **fails the workflow task** with a clear error (no append). Server may retry with same or different worker; eventually workflow is marked failed for operator intervention.

### 8.4 Throttling and backpressure

- **RL-1, RL-2:** Frontend (or a dedicated middleware) counts requests per namespace (or per task queue); when over limit, return `RESOURCE_EXHAUSTED` or 429 with optional Retry-After. Clients and workers back off.

### 8.5 Graceful shutdown (NF-16)

- **Frontend:** Stop accepting new requests; drain in-flight RPCs.
- **History:** Stop accepting new shard ownership; complete in-flight writes; hand off shards if applicable.
- **Matching:** Stop new polls; return existing tasks; drain in-flight deliveries.
- **Workers:** Stop polling; complete in-flight workflow and activity tasks; then exit.

---

## 9. Technology recommendations

| Area | Recommendation | Rationale |
|------|----------------|-----------|
| **RPC** | gRPC + Protobuf | Performance, schema, streaming (long poll), multi-language (DS-1). |
| **Primary store** | PostgreSQL or MySQL | Transactions, append-only tables, range reads; good operational fit. Alternative: Cassandra for very high write scale. |
| **Visibility store** | Same SQL DB (separate schema) or Elasticsearch | SQL: simplicity, one DB. ES: rich search (OB-2, OB-3). |
| **Membership** | etcd, Consul, or custom (e.g. Ringpop-style) | Shard and queue ownership; failure detection. |
| **SDK** | Java (or Go) first | Replay library, determinism rules, versioning (WV-*). |

---

## 10. Glossary and references

**Glossary:** See [req.md §9](req.md#9-glossary).

**References:**  
- [req.md](req.md) — System requirements (source of truth).  
- [Temporal Server](https://docs.temporal.io/temporal-service/temporal-server)  
- [Temporal Persistence](https://docs.temporal.io/temporal-service/persistence)  
- [Temporal Visibility](https://docs.temporal.io/visibility)  
- [Events and Event History](https://docs.temporal.io/workflow-execution/event)

---

*This HLD is the design baseline for the distributed task orchestrator. Detailed design (APIs, schemas, DB DDL) and implementation should trace to both req.md and this document.*
