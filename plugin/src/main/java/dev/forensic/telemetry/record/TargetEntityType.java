package dev.forensic.telemetry.record;

/** Stable wire codes for target-box entity classes. Append only; never use enum ordinals. */
public final class TargetEntityType {
    public static final int UNKNOWN = 0;
    public static final int PLAYER = 1;
    public static final int END_CRYSTAL = 2;
    public static final int LIVING_OTHER = 3;
    public static final int OTHER = 4;

    private TargetEntityType() {}
}
