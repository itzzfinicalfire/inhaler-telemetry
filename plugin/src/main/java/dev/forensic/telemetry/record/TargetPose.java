package dev.forensic.telemetry.record;

/** Stable wire codes for target-box poses. UNKNOWN is explicit, never inferred downstream. */
public final class TargetPose {
    public static final int UNKNOWN = 0;
    public static final int STANDING = 1;
    public static final int SNEAKING = 2;
    public static final int SWIMMING = 3;
    public static final int FALL_FLYING = 4;
    public static final int SLEEPING = 5;
    public static final int SPIN_ATTACK = 6;

    private TargetPose() {}
}
