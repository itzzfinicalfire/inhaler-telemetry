# Scale-readiness programme

> **Purpose:** move Inhaler telemetry from a reliable observation collector toward a measurable, privacy-conscious research pipeline that can be evaluated under realistic combat behaviour and increasing player concurrency.
>
> **Status:** research plan and acceptance criteria. This document does not claim that target-geometry capture, a labelled corpus, human-playtest results, detector operating points, or thousand-player capacity have already been delivered.

## Executive position

"Ingests telemetry" is not the same as "is validated", and "passes a synthetic benchmark" is not the same as "works against human players". Inhaler should advance through five independent gates:

1. **Capture fidelity** — record enough server-authoritative context to reconstruct the scene without silently substituting guessed hitboxes.
2. **Dataset integrity** — keep ground-truth labels separate from raw observations, with provenance and reviewer disagreement recorded.
3. **Behavioural validity** — evaluate on consented real-human sessions and separately controlled assisted sessions.
4. **Statistical validity** — report false-positive burden and detection performance with uncertainty, not a single accuracy number.
5. **Operational capacity** — demonstrate that the entire pipeline sustains the target workload while preserving data, isolating failures, and keeping the Minecraft tick loop healthy.

A gate is complete only when its evidence is reproducible and reviewable. Missing evidence is NOT VALIDATED, not a pass.

## System map

The intended flow separates capture, transport, storage, labelling, evaluation, and report generation. Raw observations are immutable evidence; labels and detector outputs are separate derived records.

~~~mermaid
flowchart LR
    A["Paper / Purpur server"] --> B["Telemetry collector"]
    B --> C["Bounded ring + gap ledger"]
    C --> D["Signed HTTPS upload"]
    D --> E["Authenticated ingest"]
    E --> F["Immutable raw segments"]
    F --> G["Session reconstruction"]
    G --> H["Feature extraction"]
    F --> I["Label & provenance store"]
    H --> J["Offline evaluation"]
    I --> J
    H --> K["Report-only analysis"]
    K --> L["Review reports"]
    M["Load generator"] --> D
    M --> E
    M --> F
    M --> G
    M --> H
~~~

### Responsibility boundaries

| Layer | Owns | Must not silently do |
|---|---|---|
| Collector | Server-observed state/events, schema version, session identity, sequence and gap accounting | Make cheat decisions, mutate gameplay, invent missing scene data |
| Transport | Authentication, integrity, retries, bounded buffering | Treat a successful HTTP response as proof that a session is complete |
| Ingest/storage | Validation, idempotency, durable raw retention, access control | Rewrite raw observations or discard gaps without an audit record |
| Reconstruction | Resolve session-scoped entities and time ordering | Fill unknown values with plausible defaults |
| Labelling | Human-reviewed session/segment labels and provenance | Mix labels into the raw telemetry stream |
| Evaluation | Split discipline, metrics, confidence intervals, calibration | Tune and report on the same held-out sessions |
| Report-only analysis | Explain evidence and uncertainty for review | Kick, ban, setback, or change player/game state |

Related implementation references: [wire protocol](PROTOCOL.md), [deployment](DEPLOY.md), [privacy and retention](PRIVACY.md), and the [collector source](../plugin/src/main/java/dev/forensic/telemetry/).

---

## Gate 1 — Capture fidelity and scene reconstruction

### Current boundary

The current v2 stream contains player position/rotation/movement state and combat/mechanic control events. The fixed state record is 32 bytes. It does **not** currently carry a complete target bounding box, entity type, pose dimensions, or the exact client view at the instant an attack packet was generated. A target-centre estimate or generic standing-player dimensions must therefore be marked as an approximation.

### Required capture contract

Add a versioned, additive scene-context representation before relying on hitbox-relative features:

| Field group | Required information | Why it matters |
|---|---|---|
| Entity identity | Session-scoped entity ID, entity type identifier, entity category, spawn/despawn lifecycle | Prevents treating every target as a player and prevents ID reuse from joining unrelated entities |
| Geometry | World identifier, AABB min/max coordinates, geometry source and capture tick | Makes target-relative calculations use the server's actual collision bounds |
| Pose/state | Pose identifier, dimensions or pose-specific bounds, relevant vehicle/sleep/glide state | Captures changes that alter entity geometry |
| Attacker context | Eye position, pose, vehicle state, movement state, server tick and monotonic event sequence | Makes the attacker's observation context explicit |
| Attack context | Attacker and victim IDs, event type, event tick, sequence, cancellation/outcome where observable | Preserves event ordering and distinguishes attempts from outcomes |
| Timing/uncertainty | Server tick, capture phase, receive/event timestamp where available, ping estimate and unknown markers | Prevents server-tick samples from being mistaken for exact client packet-time state |
| Compatibility | Protocol/API version, collector build, schema version, server implementation/version | Makes cross-version comparisons auditable |

**Geometry rules**

- Store the actual server-side AABB used by the relevant server API at capture time; do not reconstruct it later from a generic player width/height constant.
- Record the world and tick with every geometry snapshot. Never compare coordinates across worlds or across an entity lifecycle boundary.
- Record whether geometry is exact-at-capture, derived, stale, or unavailable. Unknown must remain unknown.
- Capture a bounded history around combat events so reconstruction can select the nearest valid scene snapshot without assuming the latest sample is contemporaneous.
- Treat server-observed geometry as server geometry. It does not reveal the exact client-side render state or exact view angle at packet generation.
- Add explicit schema compatibility tests, golden byte fixtures, unknown-field handling, and round-trip tests before changing production capture.

**Proposed rollout**

1. Define a separate versioned scene-context record/sidecar; avoid changing the meaning or offsets of existing v2 records.
2. Implement entity lifecycle tracking and AABB/pose capture behind a disabled-by-default capture flag.
3. Add unit tests for players, non-player entities, pose changes, world changes, despawns, entity-ID reuse, and missing snapshots.
4. Run a live Paper/Purpur integration test and compare recorded bounds against the server API at the same tick.
5. Publish a schema migration note and only then enable capture for an explicitly configured test server.

**Gate evidence:** schema specification, encoder/decoder fixtures, integration-test report, measured bytes per player-hour, and a documented list of fields that remain unavailable.

## Gate 2 — A separately labelled validation corpus

Raw telemetry and ground truth must be different datasets with stable join keys. A session is not legitimate merely because no cheat was detected, and an unknown session must never be silently relabelled as legitimate.

### Label model

Use at least these top-level outcomes:

- LEGITIMATE_CONFIRMED — reviewed session with sufficient provenance to support the label.
- ASSISTED_CONFIRMED — controlled or independently substantiated assisted session, with assistance category and test provenance recorded.
- UNKNOWN — insufficient evidence, ambiguous behaviour, or incomplete review.
- EXCLUDED — corrupted, incomplete, policy-ineligible, or otherwise unsuitable for evaluation, with a reason.

Keep finer-grained assistance categories in a controlled taxonomy. Do not put cheat names, labels, or reviewer conclusions into the collector's raw event stream.

### Label record

Each label record should reference an immutable session or time-bounded segment and include:

- dataset version and label-schema version;
- pseudonymous session key and segment/tick range;
- label and optional category;
- collection protocol and test-environment identifier;
- reviewer ID or reviewer pseudonym, review timestamp, and rationale code;
- evidence references and confidence/ambiguity notes;
- independent second-review result where required;
- adjudication outcome and label-history audit trail;
- consent/notice status and retention expiry.

### Collection and review controls

- Collect only on servers where the operator has authority and participants receive clear notice; use opt-in research sessions where appropriate.
- Separate controlled assisted testing from public-player observations. Never infer a player's intent from a detector score.
- Use multiple reviewers for ambiguous/high-impact labels and preserve disagreement rather than forcing consensus.
- Keep direct identifiers and the label key in a restricted store; use pseudonymous IDs in research exports.
- Do not publish raw player movement traces or session-level identifiers in public benchmark artefacts.
- Record exclusions and missing-data reasons. Do not quietly remove difficult sessions.

### Dataset splits

Split by **player and session**, not by adjacent windows. A player's windows must not leak across train, calibration, and test partitions. Keep a final locked test set that is not used for feature selection or threshold tuning. Where enough data exists, report an additional temporal holdout to measure drift.

**Gate evidence:** versioned label schema, collection notice/protocol, reviewer guide, dataset manifest, split manifest, label agreement report, and a reproducible export process.

## Gate 3 — Real-human behavioural evaluation

Synthetic traces are useful for deterministic tests, parser coverage, and known edge cases. They cannot establish performance against human gameplay.

Build a consented evaluation programme with diverse play styles, experience levels, latency conditions, server versions, combat situations, and ordinary sources of variation: movement, knockback, target movement, occlusion, terrain, equipment/mechanics, and interruptions. Include assisted sessions only in a controlled test environment with clear provenance.

Evaluation rules:

1. Freeze the detector build and feature configuration before running a held-out evaluation.
2. Keep the evaluation operator blind to detector output while assigning ground truth where practical.
3. Include full sessions, not only hand-picked clips that already look suspicious.
4. Preserve incomplete windows, gaps, and low-information encounters as such; report coverage.
5. Analyse performance by scenario and relevant cohort, not just as one aggregate.
6. Repeat on a later time period to detect behaviour and version drift.
7. Publish enough metadata to reproduce the evaluation without exposing player identities or raw private traces.

**Gate evidence:** test protocol, consent/notice record, participant/session counts, scenario coverage, exclusion accounting, locked build hash, and independent test-set results.

## Gate 4 — False-positive burden, detection performance, and uncertainty

A single accuracy percentage is not an acceptable detector report, especially when the prevalence of assisted sessions in the test set is artificial.

### Required metrics

| Metric | Definition / reporting unit | Interpretation |
|---|---|---|
| False positives per player-hour | Confirmed legitimate player-hours that produce at least one false alert, divided by legitimate player-hours | Operational false-alert burden |
| False-positive event rate | False alert events per legitimate player-hour | Captures repeated alert noise |
| Session false-positive rate | Legitimate sessions with one or more false alerts / eligible legitimate sessions | Probability a legitimate session is flagged |
| Recall / true-positive rate | Confirmed assisted evaluation units detected / confirmed assisted units | Detection coverage on the labelled set |
| Precision | True alerts / all alerts in the evaluation set | Must be interpreted with evaluation prevalence |
| PR-AUC | Area under precision-recall curve | Useful under class imbalance |
| ROC-AUC | Area under ROC curve | Secondary ranking metric; not a threshold guarantee |
| Coverage | Eligible time/encounters with sufficient telemetry / total eligible time/encounters | Shows how much evidence the detector actually sees |
| Abstention rate | Evaluations returning insufficient evidence / eligible evaluations | Makes uncertainty visible |

Report player-hour and session-level confidence intervals, using methods that account for repeated observations within a player/session (for example, player/session clustered bootstrap). Do not treat thousands of correlated windows from one player as thousands of independent people.

### Threshold selection

- Choose operating points on a calibration set, never on the locked test set.
- Publish the threshold and associated false-positive burden, recall, precision, and confidence intervals together.
- Report results by detector family and overall report-level outcome.
- Preserve INSUFFICIENT_DATA / abstention as a valid outcome.
- Do not translate a probability or score into enforcement. Inhaler remains report-only.

**Gate evidence:** metric definitions, evaluation scripts, threshold-selection record, confidence intervals, per-scenario breakdowns, and a signed-off error review.

## Gate 5 — End-to-end capacity and resilience

A feature-extraction microbenchmark is not a cloud capacity result. The benchmark must exercise the same ingest, database, durable storage, queue, reconstruction, analysis, and report paths used by the deployed service.

### Workload model

Define workload in terms of concurrent players, active sessions, event rate, bytes/sec, and combat density—not just a single player count. Include realistic and bursty distributions:

- steady state: continuous movement/state samples;
- combat bursts: clustered attacks and mechanic events;
- join/quit churn: session creation, finalization, and entity lifecycle changes;
- network impairment: latency, retries, duplicate delivery, and temporary endpoint loss;
- storage pressure: slow writes, full queues, and database contention;
- recovery: worker restart, queue redelivery, and replay after an outage.

### Staged concurrency ladder

Run controlled stages such as **10 → 25 → 50 → 100 → 250 → 500 → 1,000 concurrent players**, then extend only when the preceding stage meets its SLOs. These are test stages, not a claim that the current system supports them.

At every stage, record:

- ingest requests/sec, records/sec, bytes/sec, payload-size distribution;
- p50/p95/p99 ingest and end-to-end processing latency;
- queue depth, oldest-message age, retry/redelivery count, dead-letter count;
- database pool utilization, query latency, lock waits, connection saturation;
- worker CPU, memory, GC, throughput, restart/recovery time;
- raw-segment durability, duplicate/idempotency behaviour, and gap rate;
- per-server and per-session fairness under noisy-neighbour load;
- Minecraft tick impact on representative test servers.

### Failure and recovery tests

Inject controlled failures in a non-production environment: database failover, worker termination, queue pause, storage slowdown, duplicate messages, delayed delivery, malformed authenticated payloads, and ingest unavailability. Verify that retries are bounded, idempotency prevents duplicate analysis, gaps remain visible, and recovery does not silently lose or relabel evidence.

### Capacity acceptance

Do not set arbitrary pass numbers after seeing the results. Define service-level objectives before each run, based on the product's actual operating needs. A stage passes only if:

- no unexplained raw-data loss occurs;
- duplicate delivery is safe and idempotent;
- queues drain within the declared recovery window after a burst;
- database and worker resources retain headroom;
- latency stays within the predeclared SLO;
- one noisy server cannot starve unrelated sessions;
- failure injection produces the expected recovery and audit trail;
- the Minecraft server tick loop remains within its predeclared impact budget.

**Gate evidence:** workload generator/version, infrastructure shape, configuration, raw benchmark output, dashboards, SLO sheet, failure-injection report, and reproducible runbook.

---

## Release gates and decision record

| Gate | Required proof | Status |
|---|---|---|
| 1. Capture fidelity | Versioned scene context, exact-at-capture bounds, lifecycle and integration tests | **Open** |
| 2. Labelled corpus | Provenance-backed labels, reviewer process, leakage-safe splits | **Open** |
| 3. Human evaluation | Consented real-human sessions and locked held-out evaluation | **Open** |
| 4. Statistical validity | Player-hour false-positive burden, detection metrics and uncertainty | **Open** |
| 5. Capacity | End-to-end staged concurrency and recovery evidence | **Open** |

### Current known limits

- The current collector's v2 state record is 32 bytes and does not contain target AABBs, entity type/pose, or exact client packet-time view state.
- Server-observed samples at 20 Hz do not establish the exact client view at packet generation.
- Synthetic fixtures validate deterministic capture/encoding behaviour, not human-vs-assisted discrimination.
- A successful upload or a passing unit test does not demonstrate durable end-to-end processing at scale.
- No thousand-player capacity claim should be made until the complete pipeline has passed the staged workload and recovery programme.

### Operating principles

- **Report-only:** no kick, ban, setback, packet cancellation, or gameplay mutation.
- **No silent inference:** missing geometry, gaps, stale context, and low confidence remain explicit.
- **No label leakage:** raw observations, ground truth, and detector output remain separately versioned.
- **No benchmark theatre:** publish workload, environment, limits, and failures alongside results.
- **No production enablement by documentation:** new capture remains opt-in until schema, privacy, and integration gates pass.

## Implementation sequence

1. Finalize the scene-context schema and compatibility plan.
2. Implement and integration-test capture on a dedicated test server.
3. Build the label manifest/review tooling and collection protocol.
4. Collect real-human sessions and controlled assisted sessions.
5. Freeze a baseline detector and run leakage-safe evaluation.
6. Establish SLOs, build the full workload generator, and benchmark each concurrency stage.
7. Publish the evidence bundle and close gates individually.

The target is not a headline player count. The target is a system whose evidence remains trustworthy when the data is incomplete, the behaviour is ambiguous, and the infrastructure is under pressure.
