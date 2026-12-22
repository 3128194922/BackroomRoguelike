package com.servermod.backroomroguelike.session;

import com.servermod.backroomroguelike.BackroomRoguelike;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.Collection;
import java.util.HashMap;
import java.util.Iterator;
import java.util.Map;

@Mod.EventBusSubscriber(modid = BackroomRoguelike.MOD_ID)
public final class BackroomRegionCleanup extends SavedData {
    private static final Logger LOGGER = LoggerFactory.getLogger(BackroomRoguelike.MOD_ID);
    private static final String KEY = "backroomroguelike_region_cleanup";

    private final Map<Long, PendingChunk> pending = new HashMap<>();

    private record PendingChunk(int slot, long readyAt) {
    }

    private BackroomRegionCleanup() {
    }

    public static BackroomRegionCleanup get(ServerLevel anyLevel) {
        ServerLevel overworld = anyLevel.getServer().overworld();
        return overworld.getDataStorage().computeIfAbsent(BackroomRegionCleanup::load, BackroomRegionCleanup::new, KEY);
    }

    private static BackroomRegionCleanup load(CompoundTag tag) {
        BackroomRegionCleanup data = new BackroomRegionCleanup();
        ListTag entries = tag.getList("Pending", Tag.TAG_COMPOUND);
        for (int i = 0; i < entries.size(); i++) {
            CompoundTag entry = entries.getCompound(i);
            data.pending.put(entry.getLong("Chunk"), new PendingChunk(entry.getInt("Slot"), entry.getLong("ReadyAt")));
        }
        return data;
    }

    @Override
    public CompoundTag save(CompoundTag tag) {
        ListTag entries = new ListTag();
        pending.forEach((chunk, value) -> {
            CompoundTag entry = new CompoundTag();
            entry.putLong("Chunk", chunk);
            entry.putInt("Slot", value.slot());
            entry.putLong("ReadyAt", value.readyAt());
            entries.add(entry);
        });
        tag.put("Pending", entries);
        return tag;
    }

    public static boolean isSlotPending(ServerLevel anyLevel, int slot) {
        BackroomRegionCleanup data = get(anyLevel);
        for (PendingChunk value : data.pending.values()) {
            if (value.slot() == slot) return true;
        }
        return false;
    }

    public static void queue(ServerLevel anyLevel, int slot, Collection<Long> chunks, long readyAt) {
        if (slot < 0 || chunks.isEmpty()) return;
        BackroomRegionCleanup data = get(anyLevel);
        for (long chunk : chunks) {
            data.pending.put(chunk, new PendingChunk(slot, readyAt));
        }
        data.setDirty();
    }

    @SubscribeEvent
    public static void onServerTick(TickEvent.ServerTickEvent event) {
        if (event.phase != TickEvent.Phase.END) return;
        MinecraftServer server = event.getServer();
        if (server.getTickCount() % 100 != 0) return;
        ServerLevel backroom = server.getLevel(BackroomRunManager.BACKROOM);
        if (backroom == null) return;
        BackroomRegionCleanup data = get(backroom);
        if (data.pending.isEmpty()) return;

        long now = backroom.getGameTime();
        boolean changed = false;
        Iterator<Map.Entry<Long, PendingChunk>> iterator = data.pending.entrySet().iterator();
        while (iterator.hasNext()) {
            Map.Entry<Long, PendingChunk> entry = iterator.next();
            if (entry.getValue().readyAt() > now) continue;
            ChunkPos pos = new ChunkPos(ChunkPos.getX(entry.getKey()), ChunkPos.getZ(entry.getKey()));
            if (hasPlayerNear(backroom, pos)) continue;
            if (backroom.getChunkSource().getChunkNow(pos.x, pos.z) != null) continue;
            try {
                backroom.getChunkSource().chunkMap.write(pos, null);
                iterator.remove();
                changed = true;
            } catch (RuntimeException exception) {
                LOGGER.warn("Failed to queue Backroom chunk cleanup at {}", pos, exception);
            }
        }
        if (changed) data.setDirty();
    }

    private static boolean hasPlayerNear(ServerLevel level, ChunkPos pos) {
        for (ServerPlayer player : level.players()) {
            ChunkPos playerPos = player.chunkPosition();
            if (Math.abs(playerPos.x - pos.x) <= 8 && Math.abs(playerPos.z - pos.z) <= 8) return true;
        }
        return false;
    }
}
