# Scale-readiness programme

> Purpose: turn the telemetry collector into a measurable, auditable evidence pipeline that can be evaluated for large populations. This is a plan, not a claim that the system is already production-ready for thousands of players.

This is the collector-side companion to the [Inhaler-AC scale-readiness plan](https://github.com/itzzfinicalfire/Inhaler-AC-/blob/research/scale-readiness-roadmap/docs/SCALE_READINESS.md). The collector owns observation quality, schema compatibility, bounded overhead, loss accounting, and safe delivery. Inhaler-AC owns ingest, reconstruction, analysis, review, and cloud capacity.

## Readiness architecture

~~~mermaid
flowchart LR
  A["Paper / Purpur server"] --> B["Read-only observer"]
  B --> C["Versioned state + ordered events"]
  C --> D["Bounded ring + explicit gap accounting"]
  D --> E["Signed batches over TLS"]
  E --> F["Authenticated ingest"]
  F --> G["Durable queue + object storage"]
  G --> H["Reconstruction + feature workers"]
  H --> I["Evidence package"]
  I --> J["Human review"]
  J --> K["Calibration and release gates"]
~~~

**Non-negotiable:** cloud availability must never enter the synchronous gameplay path. The collector remains observational and report-only. No punishment, packet cancellation, world mutation, or gameplay intervention is introduced.

## Current capture contract and known limits

The collector now uses schema v3 by default while retaining v1/v2 record decoding. It documents 32-byte state/control records, 20 Hz player snapshots, a 64 MiB off-heap ring, 64 KiB chunks, two-second sealing, HMAC-SHA256 request signing, and explicit gap records. State records include tick, session-scoped entity ID, position, yaw, pitch, movement flags, and ping. Control records preserve server-observed combat events and writer order within a tick.

Schema v3 adds `TARGET_BOX (0x92)` at combat events. It captures the server's actual bounding box, stable entity-type code, and player pose code. The 32-byte record uses a compact square-horizontal representation: minX/minY/minZ, shared X/Z width, and maxY. The collector emits it only when the source X/Z widths match and the float32 representation reconstructs maxX and maxZ exactly. Non-square or non-round-trippable boxes are omitted, not approximated. In the cloud, no matching target-box record means `box unknown` and `INSUFFICIENT_DATA`; there is no fallback to assumed vanilla dimensions.

This is an instantaneous server-observed combat-event box, **not** a historical client-view or lag-compensated hitbox. Event callbacks do not reveal exact packet ordering inside a client burst. Lifecycle tracking and trustworthy packet-time evidence remain separate work.

## Workstream 1 — versioned target context

**Implemented first pass:** schema v3 adds `TARGET_BOX 0x92`; the cloud reader retains v1/v2 and decodes v3; ingest accepts schema 1/2/3; the collector captures the actual server AABB, entity class, and player pose at combat events. The compact record is intentionally emitted only for square-horizontal bounds that round-trip exactly at float32 precision. Unsupported geometry is absent and must remain unscored.

**Still open:** explicit entity lifecycle/spawn-despawn context, a complete non-square AABB representation, and any trustworthy client-packet-time or lag-compensated view. The current record must not be presented as solving those problems.

Schema v3 implements a constrained 32-byte `TARGET_BOX` record. It is not a general variable-size AABB format: the collector emits it only when a square-horizontal server box can be reconstructed exactly from float32 values. A future schema extension is still required for non-square bounds or richer per-entity dimensions.

The target-context contract should include:

| Field | Required meaning |
|---|---|
| Schema and capabilities | Explicit version and capability bits; unknown optional records remain skippable |
| Session and tick | Session epoch and server tick, with source ordering semantics |
| Entity identity | Session-scoped entity ID and canonical entity type |
| Bounds | Server-observed world-space AABB. v3 stores minXYZ, shared X/Z width, and maxY; maxX/maxZ are reconstructed only after exact float32 square-width verification. Otherwise unavailable |
| Pose and state | Stable player pose code at the combat event; non-player pose is explicitly UNKNOWN |
| Lifecycle | Spawn/despawn/validity boundaries to prevent stale entity joins |
| Provenance | Capture source, server/API version, and whether a value is exact, derived, or unavailable |
| Quality | Explicit missing/invalid flags; never substitute plausible defaults |

An instantaneous server AABB is not the same as a historical client-view or lag-compensated hitbox. Record those as different evidence classes. Do not claim packet-time precision unless a trustworthy packet-time source exists.

### Compatibility rollout

1. **Done:** publish schema v3 semantics and the `TARGET_BOX` byte layout.
2. **Done:** add cloud decoding while retaining v1/v2 readers.
3. **Done:** add capture behind `capture.target-boxes` and stable entity/pose codes.
4. **In progress:** test old collector/new cloud, new collector/old cloud rejection, mixed-version sessions, unknown records, gaps, restarts, and malformed bounds.
5. **Done for v3:** preserve existing v1/v2 offsets and meanings; add a new schema version for the new record.
6. **Open:** measure bounding-box API allocation and event-path overhead on live Paper servers; keep network work asynchronous.

## Workstream 2 — independent ground-truth dataset

Raw telemetry and ground-truth labels must be separate artifacts. The collector must not decide whether a session is legitimate or assisted. Labels belong in a controlled evaluation registry with provenance, reviewer, timestamp, confidence, and adjudication history.

Recommended label states:

- LEGITIMATE_CONFIRMED — legitimate session independently reviewed and documented.
- ASSISTED_CONFIRMED — assisted condition documented and independently verified.
- UNKNOWN — ground truth is insufficient.
- DISPUTED — reviewers disagree or evidence is incomplete.
- EXCLUDED — corrupted, contaminated, or out-of-scope sample, with a reason.

Do not force ambiguous sessions into a binary class. Preserve assisted subtype/version metadata. Collect only with appropriate participant notice/consent and server-owner authorization. Avoid chat, credentials, unrelated personal data, and unnecessary identity retention.

Build coverage across independent players and sessions, PvP modes, input conditions, latency/jitter/loss, server TPS, target movement, occlusion, and ordinary gameplay variation. Split train/calibration/test data by **player and session**, not random adjacent windows. Keep a final holdout untouched during tuning. Generated traces remain useful for deterministic tests, but are not a substitute for real human-play evaluation.

## Workstream 3 — detector quality and uncertainty

For each detector and supported scenario, report:

- False positives per 100 eligible player-hours, with raw numerator and denominator.
- False positives per reviewed encounter.
- True-positive rate / recall and precision on the independently labelled holdout.
- Confidence intervals and sample sizes.
- Coverage: fraction of encounters with enough data to evaluate.
- INSUFFICIENT_DATA rate and causes.
- Breakdowns by latency, server version, mode, entity/pose class, and relevant input conditions.

Eligible player-hours must not be confused with successfully uploaded hours. Report telemetry coverage and gaps beside every rate. Zero observed false positives is not proof of zero risk. Do not promote thresholds on synthetic-only results.

## Workstream 4 — frozen evaluation

Every evaluation must pin the collector version, schema, cloud commit, reconstruction version, feature version, detector configuration, dataset manifest, label revision, split definition, and run parameters. Preserve immutable outputs and append corrections rather than overwriting historical results. Record reviewer disagreements and appeals.

## Workstream 5 — collector performance and safety

Measure the observer on a real server under representative combat load. Report p50/p95/p99 tick-time overhead, allocations, CPU, memory, ring occupancy, upload throughput, retry backlog, and dropped-record/gap rate. Include idle, normal, burst, network-outage, restart, and recovery scenarios.

Suggested progression (not a capacity claim):

| Stage | Concurrent players | Duration | Purpose |
|---|---:|---:|---|
| A | 1–10 | 30 min | Functional baseline and trace inspection |
| B | 25–50 | 1 h | Capture overhead and burst behaviour |
| C | 100–250 | 2 h | Sustained capture, memory and upload stability |
| D | 500 | 4 h | Backlog, recovery and resource trends |
| E | 1,000 | 4 h+ | Full-pipeline soak with realistic combat mix |
| F | 2,000+ | 8 h+ | Capacity and recovery gate after earlier stages pass |

Run load generation in an isolated test environment, not customer production servers. Include uneven player activity and synchronized bursts, not only evenly spaced synthetic events. A stage passes only when predeclared service objectives, data integrity, and recovery criteria are met.

## Exit gates

- [ ] Target-context schema reviewed, versioned, documented, and compatibility-tested.
- [ ] Collector captures actual server AABBs, entity types, pose and lifecycle context where exposed; unavailable values are explicit.
- [ ] Read-only architecture tests pass; observer overhead meets a predeclared tick-budget objective.
- [ ] Loss, retry, ring saturation, restart, and network-outage behaviour are measured.
- [ ] Consent/authorization and label provenance are documented.
- [ ] Human-play corpus has independent player/session splits and a frozen holdout.
- [ ] Metrics include denominators, confidence intervals, coverage, and INSUFFICIENT_DATA.
- [ ] Full pipeline is load-tested end-to-end with progressively higher concurrency and recovery tests.
- [ ] No accuracy or capacity claim is published without reviewed run artifacts.

## Explicit non-claims

This plan does not claim that the current schema captures exact target hitboxes. It does not claim a labelled real-world assisted-play corpus, validated detection rates, a known false-positive rate, or demonstrated support for thousands of concurrent players. It does not authorize automated punishment. A collector benchmark alone does not establish cloud capacity.

**Evidence first. Unknown stays unknown.**

## Implementation progress

Collector implementation update: `plugin/src/main/java/dev/forensic/telemetry/bench/BenchMain.java` now includes a staged synthetic collector scale matrix (10, 50, 100, 250, 500, 1,000, and 2,000 simulated players). The run accounts for state/control records, ring draining, peak queued records, and dropped records. `BenchTest` verifies record accounting at 2,000 simulated players. This measures the collector hot path only; it is not a live Paper server or end-to-end capacity claim.

The collector scale matrix prints peak queued ring records alongside throughput and loss counters. The 2,000-player test is an accounting smoke test; its zero-drop result is structural under the benchmark's drain policy and is not a capacity claim.
