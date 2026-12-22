package com.servermod.backroomroguelike.session;

public final class BackroomRules {
    public static final long RUN_MILLIS = 20L * 60L * 1000L;
    public static final long EXTRACTION_TICKS = 200L;
    public static final double EXTRACTION_RADIUS_SQ = 16.0D;
    public static final int REGION_SPACING_CHUNKS = 4096;
    public static final int REGION_SLOT_COUNT = 256;
    public static final int MAX_TRACKED_CHUNKS = 4096;
    public static final long REGION_CLEANUP_DELAY_TICKS = 400L;
    public static final long HUNTER_FIRST_SPAWN_TICKS = 1200L;
    public static final long HUNTER_RESPAWN_TICKS = 2400L;
    public static final long HUNTER_CYCLE_TICKS = 6000L;
    public static final long HUNTER_RAID_TICKS = 3600L;
    public static final int HUNTER_SPAWN_ATTEMPTS = 192;
    public static final double HUNTER_MIN_DISTANCE = 32.0D;
    public static final double HUNTER_MAX_DISTANCE = 40.0D;
    public static final double HUNTER_MOVE_SPEED = 1.2D;

    private BackroomRules() {
    }

    public static long runMillis() {
        return RUN_MILLIS;
    }
}
