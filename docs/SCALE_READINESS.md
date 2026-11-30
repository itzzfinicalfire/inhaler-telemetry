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

The current collector documents 32-byte state/control records, 20 Hz player snapshots, a 64 MiB off-heap ring, 64 KiB chunks, two-second sealing, HMAC-SHA256 request signing, and explicit gap records. State records include tick, session-scoped entity ID, position, yaw, pitch, movement flags, and ping. Control records preserve server-observed combat events and writer order within a tick.

This is useful forensic context, but it is **not an exact historical target-hitbox feed**. The current public schema does not provide a complete per-target AABB snapshot, canonical entity type, pose dimensions, or a client-packet-time view sample. Event callbacks are server observations; they do not reveal exact packet ordering inside a client burst. The cloud must not replace missing geometry with assumed dimensions and then describe the result as exact.

## Workstream 1 — versioned target context

Design a backwards-compatible schema extension before changing the fixed-width record layout. Prefer a separately versioned typed context record or companion sidecar segment over squeezing variable entity metadata into the existing 32-byte slot.

The target-context contract should include:

| Field | Required meaning |
|---|---|
| Schema and capabilities | Explicit version and capability bits; unknown optional records remain skippable |
| Session and tick | Session epoch and server tick, with source ordering semantics |
| Entity identity | Session-scoped entity ID and canonical entity type |
| Bounds | World-space AABB min/max XYZ from the server's actual bounding box at the observation point |
| Pose and state | Pose identifier and relevant dimensions/state at that tick |
| Lifecycle | Spawn/despawn/validity boundaries to prevent stale entity joins |
| Provenance | Capture source, server/API version, and whether a value is exact, derived, or unavailable |
| Quality | Explicit missing/invalid flags; never substitute plausible defaults |

An instantaneous server AABB is not the same as a historical client-view or lag-compensated hitbox. Record those as different evidence classes. Do not claim packet-time precision unless a trustworthy packet-time source exists.

### Compatibility rollout

1. Publish schema semantics before implementation.
2. Add readers first; unknown optional records must be skipped without desynchronizing the stream.
3. Add capture behind an explicit feature flag and declare capabilities in session metadata.
4. Test old collector to new cloud, new collector to old cloud, mixed-version sessions, unknown records, gaps, restarts, and malformed bounds.
5. Preserve existing v1/v2 offsets and meanings. Introduce a new schema version for incompatible changes.
6. Keep observer work bounded on the game thread; expensive serialization and network work stay asynchronous.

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
