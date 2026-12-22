package com.servermod.backroomroguelike.session;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.saveddata.SavedData;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

public final class BackroomRecoveryData extends SavedData {
    private static final String KEY = "backroomroguelike_recovery";

    private final Map<UUID, List<ItemStack>> snapshots = new HashMap<>();

    public static BackroomRecoveryData get(ServerLevel anyLevel) {
        ServerLevel overworld = anyLevel.getServer().overworld();
        return overworld.getDataStorage().computeIfAbsent(BackroomRecoveryData::load, BackroomRecoveryData::new, KEY);
    }

    private static BackroomRecoveryData load(CompoundTag tag) {
        BackroomRecoveryData data = new BackroomRecoveryData();
        ListTag entries = tag.getList("Snapshots", Tag.TAG_COMPOUND);
        for (int i = 0; i < entries.size(); i++) {
            CompoundTag entry = entries.getCompound(i);
            try {
                UUID player = entry.getUUID("Player");
                List<ItemStack> items = new ArrayList<>();
                ListTag savedItems = entry.getList("Items", Tag.TAG_COMPOUND);
                for (int index = 0; index < savedItems.size(); index++) {
                    ItemStack stack = ItemStack.of(savedItems.getCompound(index));
                    if (!stack.isEmpty()) items.add(stack);
                }
                if (!items.isEmpty()) data.snapshots.put(player, items);
            } catch (IllegalArgumentException ignored) {
            }
        }
        return data;
    }

    @Override
    public CompoundTag save(CompoundTag tag) {
        ListTag entries = new ListTag();
        snapshots.forEach((player, items) -> {
            CompoundTag entry = new CompoundTag();
            entry.putUUID("Player", player);
            ListTag savedItems = new ListTag();
            for (ItemStack stack : items) {
                if (!stack.isEmpty()) savedItems.add(stack.save(new CompoundTag()));
            }
            entry.put("Items", savedItems);
            entries.add(entry);
        });
        tag.put("Snapshots", entries);
        return tag;
    }

    public void capture(UUID player, List<ItemStack> items) {
        if (items.isEmpty()) return;
        List<ItemStack> copies = new ArrayList<>(items.size());
        for (ItemStack stack : items) {
            if (!stack.isEmpty()) copies.add(stack.copy());
        }
        if (copies.isEmpty()) return;
        snapshots.put(player, copies);
        setDirty();
    }

    public List<ItemStack> copy(UUID player) {
        List<ItemStack> items = snapshots.get(player);
        if (items == null) return List.of();
        List<ItemStack> copies = new ArrayList<>(items.size());
        for (ItemStack stack : items) copies.add(stack.copy());
        return copies;
    }

    public void clear(UUID player) {
        if (snapshots.remove(player) != null) setDirty();
    }

    public static boolean claim(ServerPlayer player) {
        BackroomRecoveryData data = get(player.serverLevel());
        List<ItemStack> items = data.copy(player.getUUID());
        if (items.isEmpty()) return false;
        if (player.getInventory().getFreeSlot() < items.size()) return false;

        data.clear(player.getUUID());
        for (ItemStack stack : items) {
            if (!player.getInventory().add(stack)) player.drop(stack, false);
        }
        return true;
    }
}
