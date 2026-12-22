package com.servermod.backroomroguelike.session;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.saveddata.SavedData;

import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

public final class BackroomRunData extends SavedData {
    private static final String KEY = "backroomroguelike_runs";

    private long nextRegion;
    private final Map<UUID, Run> runs = new HashMap<>();
    private final Map<UUID, Set<Long>> visitedChunks = new HashMap<>();

    public record Run(long enteredAt, long deadlineAt, int originChunkX, int originChunkZ, int regionSlot,
                      ResourceLocation originDimension, double originX, double originY, double originZ,
                      float originYaw, float originPitch, String originGameMode, RunState state) {
        public Run withState(RunState newState) {
            return new Run(enteredAt, deadlineAt, originChunkX, originChunkZ, regionSlot,
                    originDimension, originX, originY, originZ, originYaw, originPitch, originGameMode, newState);
        }
    }

    public record FinishedRun(Run run, Set<Long> visitedChunks) {
    }

    public static BackroomRunData get(ServerLevel anyLevel) {
        ServerLevel overworld = anyLevel.getServer().overworld();
        return overworld.getDataStorage().computeIfAbsent(BackroomRunData::load, BackroomRunData::new, KEY);
    }

    public static long runMillis() {
        return BackroomRules.RUN_MILLIS;
    }

    private static BackroomRunData load(CompoundTag tag) {
        BackroomRunData data = new BackroomRunData();
        data.nextRegion = tag.getLong("NextRegion");
        ListTag entries = tag.getList("Runs", Tag.TAG_COMPOUND);
        for (int i = 0; i < entries.size(); i++) {
            CompoundTag entry = entries.getCompound(i);
            try {
                UUID id = entry.getUUID("Player");
                long enteredAt = entry.getLong("EnteredAt");
                long deadlineAt = entry.contains("DeadlineAt")
                        ? entry.getLong("DeadlineAt")
                        : enteredAt + BackroomRules.RUN_MILLIS;
                int chunkX = entry.getInt("ChunkX");
                int chunkZ = entry.getInt("ChunkZ");
                int regionSlot = entry.contains("RegionSlot") ? entry.getInt("RegionSlot") : -1;
                ResourceLocation originDimension = entry.contains("OriginDimension")
                        ? ResourceLocation.tryParse(entry.getString("OriginDimension"))
                        : new ResourceLocation("minecraft", "overworld");
                if (originDimension == null) originDimension = new ResourceLocation("minecraft", "overworld");
                double originX = entry.getDouble("OriginX");
                double originY = entry.getDouble("OriginY");
                double originZ = entry.getDouble("OriginZ");
                float originYaw = entry.getFloat("OriginYaw");
                float originPitch = entry.getFloat("OriginPitch");
                String originGameMode = entry.contains("OriginGameMode")
                        ? entry.getString("OriginGameMode")
                        : GameType.SURVIVAL.name();
                RunState state = RunState.ACTIVE;
                if (entry.contains("State")) {
                    try {
                        state = RunState.valueOf(entry.getString("State"));
                    } catch (IllegalArgumentException ignored) {
                        state = RunState.ACTIVE;
                    }
                }
                data.runs.put(id, new Run(enteredAt, deadlineAt, chunkX, chunkZ, regionSlot,
                        originDimension, originX, originY, originZ, originYaw, originPitch, originGameMode, state));
            } catch (IllegalArgumentException ignored) {
            }
        }

        ListTag visited = tag.getList("Visited", Tag.TAG_COMPOUND);
        for (int i = 0; i < visited.size(); i++) {
            CompoundTag entry = visited.getCompound(i);
            try {
                UUID id = entry.getUUID("Player");
                Set<Long> chunks = new LinkedHashSet<>();
                for (long chunk : entry.getLongArray("Chunks")) chunks.add(chunk);
                data.visitedChunks.put(id, chunks);
            } catch (IllegalArgumentException ignored) {
            }
        }
        return data;
    }

    @Override
    public CompoundTag save(CompoundTag tag) {
        tag.putLong("NextRegion", nextRegion);
        ListTag entries = new ListTag();
        runs.forEach((uuid, run) -> {
            CompoundTag entry = new CompoundTag();
            entry.putUUID("Player", uuid);
            entry.putLong("EnteredAt", run.enteredAt());
            entry.putLong("DeadlineAt", run.deadlineAt());
            entry.putInt("ChunkX", run.originChunkX());
            entry.putInt("ChunkZ", run.originChunkZ());
            entry.putInt("RegionSlot", run.regionSlot());
            entry.putString("OriginDimension", run.originDimension().toString());
            entry.putDouble("OriginX", run.originX());
            entry.putDouble("OriginY", run.originY());
            entry.putDouble("OriginZ", run.originZ());
            entry.putFloat("OriginYaw", run.originYaw());
            entry.putFloat("OriginPitch", run.originPitch());
            entry.putString("OriginGameMode", run.originGameMode());
            entry.putString("State", run.state().name());
            entries.add(entry);
        });
        tag.put("Runs", entries);

        ListTag visited = new ListTag();
        visitedChunks.forEach((uuid, chunks) -> {
            if (chunks.isEmpty()) return;
            CompoundTag entry = new CompoundTag();
            entry.putUUID("Player", uuid);
            long[] packed = new long[chunks.size()];
            int index = 0;
            for (long chunk : chunks) packed[index++] = chunk;
            entry.putLongArray("Chunks", packed);
            visited.add(entry);
        });
        tag.put("Visited", visited);
        return tag;
    }

    public Run start(ServerPlayer player) {
        int chosenSlot = -1;
        for (int attempt = 0; attempt < BackroomRules.REGION_SLOT_COUNT; attempt++) {
            int candidate = (int) Math.floorMod(nextRegion++, BackroomRules.REGION_SLOT_COUNT);
            boolean active = runs.values().stream().anyMatch(run -> run.regionSlot() == candidate);
            if (!active && !BackroomRegionCleanup.isSlotPending(player.serverLevel(), candidate)) {
                chosenSlot = candidate;
                break;
            }
        }
        if (chosenSlot < 0) return null;

        long now = System.currentTimeMillis();
        int originX = Math.multiplyExact(chosenSlot + 1, BackroomRules.REGION_SPACING_CHUNKS);
        int originZ = -originX;
        Run run = new Run(now, now + BackroomRules.RUN_MILLIS, originX, originZ, chosenSlot,
                player.level().dimension().location(), player.getX(), player.getY(), player.getZ(),
                player.getYRot(), player.getXRot(), player.gameMode.getGameModeForPlayer().name(), RunState.ENTERING);
        runs.put(player.getUUID(), run);
        visitedChunks.put(player.getUUID(), new LinkedHashSet<>());
        setDirty();
        return run;
    }

    public Run get(UUID player) {
        return runs.get(player);
    }

    public void setState(UUID player, RunState state) {
        Run run = runs.get(player);
        if (run == null) return;
        runs.put(player, run.withState(state));
        setDirty();
    }

    public void trackChunk(UUID player, ChunkPos pos) {
        Run run = runs.get(player);
        if (run == null || run.state() != RunState.ACTIVE) return;
        Set<Long> chunks = visitedChunks.computeIfAbsent(player, ignored -> new LinkedHashSet<>());
        if (chunks.size() < BackroomRules.MAX_TRACKED_CHUNKS) {
            if (chunks.add(pos.toLong())) setDirty();
        }
    }

    public FinishedRun finish(UUID player) {
        Run run = runs.remove(player);
        Set<Long> chunks = visitedChunks.remove(player);
        if (run != null || chunks != null) setDirty();
        return new FinishedRun(run, chunks == null ? Set.of() : new HashSet<>(chunks));
    }
}
