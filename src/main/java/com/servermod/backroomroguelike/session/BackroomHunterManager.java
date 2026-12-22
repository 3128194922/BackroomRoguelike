package com.servermod.backroomroguelike.session;

import com.servermod.backroomroguelike.BackroomRoguelike;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.MobSpawnType;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraftforge.event.ForgeEventFactory;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.entity.EntityJoinLevelEvent;
import net.minecraftforge.event.entity.living.LivingDeathEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.registries.ForgeRegistries;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.Iterator;
import java.util.Map;
import java.util.UUID;

@Mod.EventBusSubscriber(modid = BackroomRoguelike.MOD_ID)
public final class BackroomHunterManager {
    private static final Logger LOGGER = LoggerFactory.getLogger(BackroomRoguelike.MOD_ID);
    private static final String ENTITY_ID = "mutantmore:mutant_wither_skeleton";
    private static final String OWNER_KEY = "backroomroguelike_hunter_owner";
    private static final String RUN_KEY = "backroomroguelike_hunter_run";
    private static final String LEGACY_OWNER_KEY = "rainbow_backroom_hunter_owner";
    private static final String LEGACY_RUN_KEY = "rainbow_backroom_hunter_run";
    private static final int[] VERTICAL_OFFSETS = {0, -1, 1, -2, 2};

    private BackroomHunterManager() {
    }

    @SubscribeEvent
    public static void onServerTick(TickEvent.ServerTickEvent event) {
        if (event.phase != TickEvent.Phase.END) return;
        MinecraftServer server = event.getServer();
        if (server.getTickCount() % 20 != 0) return;
        ServerLevel backroom = server.getLevel(BackroomRunManager.BACKROOM);
        if (backroom != null) tick(backroom);
    }

    public static void onRunFinished(ServerLevel anyLevel, UUID playerId, BackroomRunData.Run run) {
        BackroomHunterData data = BackroomHunterData.get(anyLevel);
        BackroomHunterData.HunterState state = data.get(playerId);
        ServerLevel backroom = anyLevel.getServer().getLevel(BackroomRunManager.BACKROOM);
        if (backroom != null) {
            if (state != null) discardHunter(backroom, state.hunterId);
            discardOwnedHunters(backroom, playerId, String.valueOf(run.enteredAt()));
        }
        data.remove(playerId);
    }

    @SubscribeEvent
    public static void onHunterJoin(EntityJoinLevelEvent event) {
        Entity entity = event.getEntity();
        CompoundTag data = entity.getPersistentData();
        String legacyOwner = data.getString(LEGACY_OWNER_KEY);
        if (!legacyOwner.isEmpty()) {
            event.setCanceled(true);
            entity.discard();
            return;
        }
        String ownerText = data.getString(OWNER_KEY);
        if (ownerText.isEmpty() || !(event.getLevel() instanceof ServerLevel level)
                || level.dimension() != BackroomRunManager.BACKROOM) return;

        UUID owner;
        try {
            owner = UUID.fromString(ownerText);
        } catch (IllegalArgumentException exception) {
            event.setCanceled(true);
            entity.discard();
            return;
        }
        BackroomRunData.Run run = BackroomRunData.get(level).get(owner);
        BackroomHunterData.HunterState state = BackroomHunterData.get(level).get(owner);
        boolean valid = run != null && run.state() == RunState.ACTIVE
                && String.valueOf(run.enteredAt()).equals(data.getString(RUN_KEY))
                && state != null && entity.getUUID().equals(state.hunterId);
        if (!valid) {
            event.setCanceled(true);
            entity.discard();
        }
    }

    @SubscribeEvent
    public static void onHunterDeath(LivingDeathEvent event) {
        Entity entity = event.getEntity();
        String ownerText = entity.getPersistentData().getString(OWNER_KEY);
        if (ownerText.isEmpty() || !(entity.level() instanceof ServerLevel level)) return;
        try {
            UUID owner = UUID.fromString(ownerText);
            BackroomHunterData data = BackroomHunterData.get(level);
            BackroomHunterData.HunterState state = data.get(owner);
            if (state != null && entity.getUUID().equals(state.hunterId)) {
                state.hunterId = null;
                data.markDirty();
            }
        } catch (IllegalArgumentException ignored) {
        }
    }

    private static void tick(ServerLevel level) {
        BackroomRunData runs = BackroomRunData.get(level);
        BackroomHunterData data = BackroomHunterData.get(level);
        long now = System.currentTimeMillis();
        boolean dirty = false;

        for (Entity entity : level.getAllEntities()) {
            if (!entity.getPersistentData().getString(LEGACY_OWNER_KEY).isEmpty()) {
                entity.discard();
            }
        }

        Iterator<Map.Entry<UUID, BackroomHunterData.HunterState>> iterator = data.states().entrySet().iterator();
        while (iterator.hasNext()) {
            Map.Entry<UUID, BackroomHunterData.HunterState> entry = iterator.next();
            BackroomRunData.Run run = runs.get(entry.getKey());
            if (run == null || run.state() != RunState.ACTIVE || now >= run.deadlineAt()) {
                discardHunter(level, entry.getValue().hunterId);
                iterator.remove();
                dirty = true;
            }
        }

        for (ServerPlayer player : level.players()) {
            BackroomRunData.Run run = runs.get(player.getUUID());
            if (run == null || run.state() != RunState.ACTIVE) continue;
            BackroomHunterData.HunterState state = data.getOrCreate(player.getUUID(), String.valueOf(run.enteredAt()));
            long elapsedTicks = Math.max(0L, (now - run.enteredAt()) / 50L);
            Entity entity = state.hunterId == null ? null : level.getEntity(state.hunterId);
            if (entity != null && (!entity.isAlive() || entity.isRemoved())) {
                state.hunterId = null;
                entity = null;
                dirty = true;
            }

            boolean extracting = BackroomRunManager.isExtracting(player);
            boolean raid = extracting || elapsedTicks % BackroomRules.HUNTER_CYCLE_TICKS < BackroomRules.HUNTER_RAID_TICKS;
            if (raid != state.raid) {
                state.raid = raid;
                player.sendSystemMessage(Component.literal(raid
                        ? "[后室] 袭击开始，追猎者将进入高频追击。"
                        : "[后室] 袭击结束，追猎者进入低频追踪。"));
                if (!raid && entity instanceof Mob mob) {
                    mob.setTarget(null);
                    mob.getNavigation().stop();
                }
                state.nextMoveTick = 0L;
                dirty = true;
            }

            if (extracting && !state.extractionWave) {
                state.extractionWave = true;
                if (entity == null) entity = spawnHunter(level, player, run, state);
                dirty = true;
            }
            if (elapsedTicks >= state.nextSpawnTicks) {
                state.nextSpawnTicks = elapsedTicks + BackroomRules.HUNTER_RESPAWN_TICKS;
                if (entity == null) entity = spawnHunter(level, player, run, state);
                dirty = true;
            }

            if (entity instanceof Mob mob && level.getGameTime() >= state.nextMoveTick) {
                if (mob.getTarget() == null || !mob.getTarget().isAlive()) mob.setTarget(player);
                mob.getNavigation().moveTo(player, BackroomRules.HUNTER_MOVE_SPEED);
                state.nextMoveTick = level.getGameTime() + (raid ? 20L : 600L);
                dirty = true;
            }
        }

        if (dirty) data.markDirty();
    }

    private static Entity spawnHunter(ServerLevel level, ServerPlayer player, BackroomRunData.Run run,
                                      BackroomHunterData.HunterState state) {
        EntityType<?> type = ForgeRegistries.ENTITY_TYPES.getValue(new ResourceLocation(ENTITY_ID));
        if (type == null) {
            LOGGER.warn("Hunter entity type {} is not registered", ENTITY_ID);
            return null;
        }
        Entity created = type.create(level);
        if (!(created instanceof Mob mob)) {
            if (created != null) created.discard();
            return null;
        }

        for (int attempt = 0; attempt < BackroomRules.HUNTER_SPAWN_ATTEMPTS; attempt++) {
            double angle = level.random.nextDouble() * 6.283185307179586D;
            double radius = BackroomRules.HUNTER_MIN_DISTANCE
                    + level.random.nextDouble() * (BackroomRules.HUNTER_MAX_DISTANCE - BackroomRules.HUNTER_MIN_DISTANCE);
            double x = Math.floor(player.getX() + Math.cos(angle) * radius) + 0.5D;
            double z = Math.floor(player.getZ() + Math.sin(angle) * radius) + 0.5D;
            double distanceSq = (x - player.getX()) * (x - player.getX()) + (z - player.getZ()) * (z - player.getZ());
            if (distanceSq < BackroomRules.HUNTER_MIN_DISTANCE * BackroomRules.HUNTER_MIN_DISTANCE
                    || distanceSq > BackroomRules.HUNTER_MAX_DISTANCE * BackroomRules.HUNTER_MAX_DISTANCE) continue;
            double y = Math.floor(player.getY()) + VERTICAL_OFFSETS[attempt % VERTICAL_OFFSETS.length];
            mob.moveTo(x, y, z, 0.0F, 0.0F);
            if (!isSafeSpawn(level, mob)) continue;

            mob.getPersistentData().putString(OWNER_KEY, player.getUUID().toString());
            mob.getPersistentData().putString(RUN_KEY, String.valueOf(run.enteredAt()));
            ForgeEventFactory.onFinalizeSpawn(mob, level, level.getCurrentDifficultyAt(mob.blockPosition()),
                    MobSpawnType.EVENT, null, null);
            if (!isSafeSpawn(level, mob)) continue;
            mob.setPersistenceRequired();
            state.hunterId = mob.getUUID();
            if (!level.addFreshEntity(mob)) {
                state.hunterId = null;
                mob.discard();
                continue;
            }
            mob.setTarget(player);
            player.sendSystemMessage(Component.literal("[后室] 追猎者已出现。"));
            playWarningSound(player);
            return mob;
        }

        mob.discard();
        LOGGER.debug("No safe hunter spawn position found for {}", player.getUUID());
        return null;
    }

    private static boolean isSafeSpawn(ServerLevel level, Mob mob) {
        AABB box = mob.getBoundingBox();
        int minX = Mth.floor(box.minX);
        int maxX = Mth.floor(box.maxX - 0.000001D);
        int minZ = Mth.floor(box.minZ);
        int maxZ = Mth.floor(box.maxZ - 0.000001D);
        int feetY = Mth.floor(mob.getY());
        if (feetY <= level.getMinBuildHeight() || box.maxY >= level.getMaxBuildHeight()) return false;
        for (int x = minX; x <= maxX; x++) {
            for (int z = minZ; z <= maxZ; z++) {
                BlockPos support = new BlockPos(x, feetY - 1, z);
                if (!level.hasChunkAt(support)) return false;
                BlockState floor = level.getBlockState(support);
                if (!floor.getFluidState().isEmpty() || !floor.isFaceSturdy(level, support, Direction.UP)) return false;
            }
        }
        return level.noCollision(mob, box) && !level.containsAnyLiquid(box);
    }

    private static void discardHunter(ServerLevel level, UUID hunterId) {
        if (hunterId == null) return;
        Entity entity = level.getEntity(hunterId);
        if (entity != null) entity.discard();
    }

    private static void discardOwnedHunters(ServerLevel level, UUID owner, String runId) {
        for (Entity entity : level.getAllEntities()) {
            CompoundTag data = entity.getPersistentData();
            if (owner.toString().equals(data.getString(OWNER_KEY))
                    && runId.equals(data.getString(RUN_KEY))) {
                entity.discard();
            }
        }
    }

    private static void playWarningSound(ServerPlayer player) {
        SoundEvent sound = ForgeRegistries.SOUND_EVENTS.getValue(new ResourceLocation("rainbow", "voice.warning"));
        if (sound != null) player.playNotifySound(sound, SoundSource.PLAYERS, 1.0F, 1.0F);
    }
}
