package com.servermod.backroomroguelike.session;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.saveddata.SavedData;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

public final class BackroomHunterData extends SavedData {
    private static final String KEY = "backroomroguelike_hunters";

    private final Map<UUID, HunterState> states = new HashMap<>();

    public static final class HunterState {
        public String runId = "";
        public UUID hunterId;
        public long nextSpawnTicks = BackroomRules.HUNTER_FIRST_SPAWN_TICKS;
        public boolean extractionWave;
        public boolean raid = true;
        public long nextMoveTick;
    }

    private BackroomHunterData() {
    }

    public static BackroomHunterData get(ServerLevel anyLevel) {
        ServerLevel overworld = anyLevel.getServer().overworld();
        return overworld.getDataStorage().computeIfAbsent(BackroomHunterData::load, BackroomHunterData::new, KEY);
    }

    private static BackroomHunterData load(CompoundTag tag) {
        BackroomHunterData data = new BackroomHunterData();
        ListTag entries = tag.getList("States", Tag.TAG_COMPOUND);
        for (int i = 0; i < entries.size(); i++) {
            CompoundTag entry = entries.getCompound(i);
            try {
                UUID player = entry.getUUID("Player");
                HunterState state = new HunterState();
                state.runId = entry.getString("Run");
                if (entry.hasUUID("Hunter")) state.hunterId = entry.getUUID("Hunter");
                state.nextSpawnTicks = entry.contains("NextSpawn")
                        ? entry.getLong("NextSpawn")
                        : BackroomRules.HUNTER_FIRST_SPAWN_TICKS;
                state.extractionWave = entry.getBoolean("ExtractionWave");
                state.raid = !entry.contains("Raid") || entry.getBoolean("Raid");
                state.nextMoveTick = entry.getLong("NextMove");
                data.states.put(player, state);
            } catch (IllegalArgumentException ignored) {
            }
        }
        return data;
    }

    @Override
    public CompoundTag save(CompoundTag tag) {
        ListTag entries = new ListTag();
        states.forEach((player, state) -> {
            CompoundTag entry = new CompoundTag();
            entry.putUUID("Player", player);
            entry.putString("Run", state.runId);
            if (state.hunterId != null) entry.putUUID("Hunter", state.hunterId);
            entry.putLong("NextSpawn", state.nextSpawnTicks);
            entry.putBoolean("ExtractionWave", state.extractionWave);
            entry.putBoolean("Raid", state.raid);
            entry.putLong("NextMove", state.nextMoveTick);
            entries.add(entry);
        });
        tag.put("States", entries);
        return tag;
    }

    public HunterState get(UUID player) {
        return states.get(player);
    }

    public HunterState getOrCreate(UUID player, String runId) {
        HunterState state = states.get(player);
        if (state == null || !state.runId.equals(runId)) {
            state = new HunterState();
            state.runId = runId;
            states.put(player, state);
            setDirty();
        }
        return state;
    }

    public void remove(UUID player) {
        if (states.remove(player) != null) setDirty();
    }

    public Map<UUID, HunterState> states() {
        return states;
    }

    public void markDirty() {
        setDirty();
    }
}
