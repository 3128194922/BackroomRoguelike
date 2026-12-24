package com.servermod.backroomroguelike.session;

public final class BackroomRules {
    public static final long RUN_MILLIS = 20L * 60L * 1000L;
    // 撤离电台音乐 backroom_extraction.ogg 实测 131.981625 秒（Vorbis 48kHz/6335118 采样），按 50ms/tick 对齐为 132 秒。
    public static final long EXTRACTION_TICKS = 2640L;
    public static final double EXTRACTION_RADIUS_SQ = 25.0D;
    public static final long EXTRACTION_OUTSIDE_GRACE_TICKS = 100L;
    public static final int REGION_SPACING_CHUNKS = 4096;
    public static final int REGION_SLOT_COUNT = 256;
    public static final int MAX_TRACKED_CHUNKS = 4096;
    public static final long REGION_CLEANUP_DELAY_TICKS = 400L;

    private BackroomRules() {
    }

    public static long runMillis() {
        return RUN_MILLIS;
    }
}
