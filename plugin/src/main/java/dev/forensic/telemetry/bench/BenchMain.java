package dev.forensic.telemetry.bench;

import com.sun.management.ThreadMXBean;
import dev.forensic.telemetry.TelemetryConfig;
import dev.forensic.telemetry.observe.ObserverTask;
import dev.forensic.telemetry.observe.PlayerSnapshot;
import dev.forensic.telemetry.observe.TrackedPlayers;
import dev.forensic.telemetry.record.RecordEncoder;
import dev.forensic.telemetry.record.TargetEntityType;
import dev.forensic.telemetry.record.TargetPose;
import dev.forensic.telemetry.ring.GapTracker;
import dev.forensic.telemetry.ring.TelemetryRing;
import java.lang.management.ManagementFactory;
import java.nio.ByteBuffer;
import java.util.Map;
import java.util.UUID;

/**
 * Hand-rolled benchmark (no JMH: one more dependency on the main-thread classpath is not worth
 * it for three loops). Run with {@code gradlew :plugin:bench}; prints ns/op tables.
 *
 * <p>What is measured:
 * <ul>
 *   <li>state encode: 1M records into a direct buffer (the per-record floor).
 *   <li>ring offer+poll: 1M offers with a draining reader (the steady-state ring path,
 *       including the volatile sequence stores).
 *   <li>observer tick: 100 scripted players x 2000 ticks (the per-player main-thread cost
 *       that must fit inside the 50ms tick budget with headroom).
 * </ul>
 *
 * <p>Allocation is measured separately in {@link BenchTest} (deterministic zero-alloc
 * assertions); wall-clock numbers here are for sizing judgment, not gates.
 */
public final class BenchMain {

    private BenchMain() {}

    public static void main(String[] args) {
        warmup();
        System.out.println("== forensic-telemetry benchmarks (ns/op, lower is better) ==");
        System.out.printf("%-28s %12.1f%n", "encodeState", benchEncode());
        System.out.printf("%-28s %12.1f%n", "ring offer+poll", benchRing());
        System.out.printf("%-28s %12.1f%n", "observer tick/player", benchObserver());
        System.out.printf("%-28s %12.1f%n", "combat tick (40 players)", benchCombatTick(40, 20_000));
        System.out.println();
        System.out.println("== synthetic collector scale (not end-to-end capacity) ==");
        System.out.printf("%-9s %12s %12s %12s %12s %12s%n",
                "players", "ns/tick", "records/s", "peak-queued", "drop-state", "drop-control");
        for (int players : new int[] {10, 50, 100, 250, 500, 1000, 2000}) {
            ScaleResult r = benchScale(players, 200);
            System.out.printf("%-9d %12.0f %12.0f %12d %12d %12d%n",
                    r.players(), r.nanosPerTick(), r.recordsPerSecond(), r.peakQueuedRecords(),
                    r.droppedState(), r.droppedControl());
        }

    }

    private static void warmup() {
        benchEncode();
        benchRing();
        benchObserver();
        benchCombatTick(40, 2_000);
    }

    static double benchEncode() {
        ByteBuffer buf = ByteBuffer.allocateDirect(32);
        int n = 1_000_000;
        long start = System.nanoTime();
        for (int i = 0; i < n; i++) {
            RecordEncoder.encodeState(buf, 0, i, 7, 100.5, 64.0, -200.25, 90f, 0f, 3, 25);
        }
        return (double) (System.nanoTime() - start) / n;
    }

    static double benchRing() {
        TelemetryRing ring = new TelemetryRing(4096 * 32, new GapTracker());
        ByteBuffer dst = ByteBuffer.allocate(4096 * 32);
        int n = 1_000_000;
        long start = System.nanoTime();
        int tick = 0;
        for (int i = 0; i < n; i++) {
            int t = tick++;
            ring.offerState(t, 7, 0, 0, 0, 0, 0, 0, 0);
            if (ring.size() >= 4096) {
                dst.clear();
                ring.drainTo(dst, 4096);
            }
        }
        return (double) (System.nanoTime() - start) / n;
    }

    static double benchObserver() {
        Map<String, String> raw = new java.util.LinkedHashMap<>();
        raw.put("buffer.bytes", Integer.toString(4096 * 32));
        raw.put("buffer.chunk-bytes", "1024");
        TelemetryConfig config = TelemetryConfig.fromRaw(raw);
        TelemetryRing ring = new TelemetryRing(4096 * 32, new GapTracker());
        TrackedPlayers tracked = new TrackedPlayers();
        for (int i = 0; i < 100; i++) {
            UUID id = UUID.nameUUIDFromBytes(("bench" + i).getBytes());
            tracked.putTestEntry(id,
                    new TrackedPlayers.Entry(null, 100 + i, new PlayerSnapshot()));
        }
        int[] tick = {0};
        ObserverTask task = new ObserverTask(config, ring, tracked,
                (player, t, snap) -> {
                    snap.entityId = 100;
                    snap.x = t;
                    snap.y = 64;
                    snap.z = 0;
                    snap.yaw = 0;
                    snap.pitch = 0;
                    snap.flags = 1;
                    snap.pingMs = 20;
                    return true;
                },
                () -> tick[0]);
        ByteBuffer drain = ByteBuffer.allocate(4096 * 32);
        int ticks = 2000;
        long start = System.nanoTime();
        for (int t = 1; t <= ticks; t++) {
            tick[0] = t;
            task.run();
            drain.clear();
            ring.drainTo(drain, 4096);
        }
        return (double) (System.nanoTime() - start) / (ticks * 100);
    }

    /**
     * One simulated tick with {@code players} tracked players, a quarter of them in a crystal
     * fight (spawn, break, swap, attack, context, damage). Returns ns per tick for the whole
     * player set. This is the number that matters for the main-thread budget.
     */
    static double benchCombatTick(int players, int ticks) {
        TelemetryRing ring = new TelemetryRing(16384 * 32, new GapTracker());
        ByteBuffer drain = ByteBuffer.allocate(16384 * 32);
        long start = System.nanoTime();
        for (int t = 1; t <= ticks; t++) {
            for (int p = 0; p < players; p++) {
                int entity = 100 + p;
                ring.offerState(t, entity, t, 64, 0, 0, 0, 1, 20);
                if (p % 4 == 0) {
                    int crystal = 10_000 + p;
                    ring.offerCrystalSpawn(t, crystal, t, 64, 0, entity);
                    ring.offerCrystalBreak(t, crystal, entity, t, 64, 0);
                    ring.offerHeldSlot(t, entity, 0, 4, 2, 4);
                    ring.offerAttack(t, entity, entity + 1, 6f);
                    ring.offerDamage(t, entity + 1, 6f, 3, entity);
                    ring.offerAttackCtx(t, entity, 2.5f, 0.9f, 4, 2, 1);
                    ring.offerTargetBox(t, entity + 1, TargetEntityType.PLAYER, TargetPose.STANDING,
                            t, 64, 0, t + 0.5, 65.5, 0.5);
                }
            }
            if (ring.size() > 8192) {
                drain.clear();
                ring.drainTo(drain, 8192);
            }
        }
        return (double) (System.nanoTime() - start) / ticks;
    }

    /** Allocated bytes on the current thread across {@code work} (warmed up by caller). */
    static long allocatedBytes(Runnable work) {
        ThreadMXBean beans = (ThreadMXBean) ManagementFactory.getThreadMXBean();
        if (!beans.isThreadAllocatedMemorySupported()) {
            throw new IllegalStateException("thread allocation measurement unsupported");
        }
        long id = Thread.currentThread().threadId();
        long before = beans.getThreadAllocatedBytes(id);
        work.run();
        return beans.getThreadAllocatedBytes(id) - before;
    }

    /** Result of a synthetic collector-only scale run; not a live-server capacity claim. */
    record ScaleResult(
            int players, int ticks, long stateRecords, long controlRecords,
            long droppedState, long droppedControl, long peakQueuedRecords,
            double nanosPerTick, double recordsPerSecond) {}

    /**
     * Synthetic collector scale test. Exercises state encoding, control encoding, ring
     * pressure and draining without Bukkit, networking, or a database. It is a sizing
     * instrument only; end-to-end capacity requires the cloud and a live server.
     */
    static ScaleResult benchScale(int players, int ticks) {
        if (players < 1 || ticks < 1) {
            throw new IllegalArgumentException("players and ticks must be positive");
        }
        TelemetryRing ring = new TelemetryRing(16384 * 32, new GapTracker());
        ByteBuffer drain = ByteBuffer.allocate(16384 * 32);
        long peak = 0;
        long drained = 0;
        long start = System.nanoTime();
        for (int t = 1; t <= ticks; t++) {
            for (int p = 0; p < players; p++) {
                int entity = 100 + p;
                ring.offerState(t, entity, t, 64, 0, 0, 0, 1, 20);
                if (p % 4 == 0) {
                    int crystal = 10_000 + p;
                    ring.offerCrystalSpawn(t, crystal, t, 64, 0, entity);
                    ring.offerCrystalBreak(t, crystal, entity, t, 64, 0);
                    ring.offerHeldSlot(t, entity, 0, 4, 2, 4);
                    ring.offerAttack(t, entity, entity + 1, 6f);
                    ring.offerDamage(t, entity + 1, 6f, 3, entity);
                    ring.offerAttackCtx(t, entity, 2.5f, 0.9f, 4, 2, 1);
                    ring.offerTargetBox(t, entity + 1, TargetEntityType.PLAYER, TargetPose.STANDING,
                            t, 64, 0, t + 0.5, 65.5, 0.5);
                }
            }
            peak = Math.max(peak, ring.size());
            if (ring.size() > 8192) {
                drain.clear();
                drained += ring.drainTo(drain, 8192);
            }
        }
        drain.clear();
        drained += ring.drainTo(drain, 16384);
        long elapsed = Math.max(1L, System.nanoTime() - start);
        long state = ring.offeredState();
        long control = ring.offeredControl();
        long total = state + control;
        if (drained + ring.size() + ring.droppedState() + ring.droppedControl() != total) {
            throw new IllegalStateException("collector benchmark could not account for every offered record");
        }
        return new ScaleResult(players, ticks, state, control, ring.droppedState(),
                ring.droppedControl(), peak, (double) elapsed / ticks,
                (double) total * 1_000_000_000.0 / elapsed);
    }

}
