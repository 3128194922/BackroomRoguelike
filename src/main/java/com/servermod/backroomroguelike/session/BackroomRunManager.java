package com.servermod.backroomroguelike.session;

import com.servermod.backroomroguelike.BackroomRoguelike;
import com.servermod.backroomroguelike.network.BackroomNetwork;
import com.servermod.backroomroguelike.registry.ModItems;
import com.servermod.backroomroguelike.registry.ModSounds;
import com.servermod.backroomroguelike.world.RoomPool;
import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.game.ClientboundStopSoundPacket;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.ChunkStatus;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.entity.EntityMobGriefingEvent;
import net.minecraftforge.event.entity.living.LivingDeathEvent;
import net.minecraftforge.event.entity.living.LivingDropsEvent;
import net.minecraftforge.event.entity.player.PlayerEvent;
import net.minecraftforge.event.entity.player.PlayerInteractEvent;
import net.minecraftforge.event.level.BlockEvent;
import net.minecraftforge.event.level.ExplosionEvent;
import net.minecraftforge.eventbus.api.Event;
import net.minecraftforge.eventbus.api.EventPriority;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

@Mod.EventBusSubscriber(modid = BackroomRoguelike.MOD_ID)
public final class BackroomRunManager {
    public static final ResourceKey<Level> BACKROOM = ResourceKey.create(Registries.DIMENSION,
            new ResourceLocation(BackroomRoguelike.MOD_ID, "backroom"));

    private static final String PLAYER_PERSISTED = "PlayerPersisted";
    private static final String RETURN_MODE_KEY = "BackroomReturnGameMode";
    private static final String KEEP_XP_KEY = "BackroomKeepXp";
    private static final String FAMILY_PHOTO_CONSUME_KEY = "BackroomFamilyPhotoConsume";

    private static final Map<UUID, Extraction> EXTRACTIONS = new HashMap<>();
    private static final Set<UUID> PENDING_ENTRIES = new HashSet<>();

    private record Extraction(BlockPos pos, long endsAt, int announcedPercent, long outsideSince, long attemptId) {
    }

    private enum FailureReason {
        DEATH,
        TIMEOUT,
        UNAUTHORIZED_EXIT
    }

    private BackroomRunManager() {
    }

    public static boolean isBackroom(Level level) {
        return level.dimension() == BACKROOM;
    }

    public static boolean enter(ServerPlayer player) {
        if (isBackroom(player.level())) return false;
        if (!RoomPool.isReady()) {
            player.sendSystemMessage(Component.literal("后室房间资源尚未成功加载，请检查数据包日志后重试。"));
            return false;
        }
        BackroomRunData data = BackroomRunData.get(player.serverLevel());
        UUID playerId = player.getUUID();
        if (data.get(playerId) != null || PENDING_ENTRIES.contains(playerId)) return false;
        ServerLevel target = player.getServer().getLevel(BACKROOM);
        if (target == null) {
            player.sendSystemMessage(Component.literal("后室维度未加载，无法进入。"));
            return false;
        }
        BackroomRunData.Run run = data.start(player);
        if (run == null) {
            player.sendSystemMessage(Component.literal("后室实例已满，请等待正在清理的实例释放。"));
            return false;
        }

        ServerLevel origin = player.serverLevel();
        int chunkX = run.originChunkX();
        int chunkZ = run.originChunkZ();
        PENDING_ENTRIES.add(playerId);
        player.sendSystemMessage(Component.literal("正在准备后室入口区块，请稍候。"));
        target.getChunkSource().getChunkFuture(chunkX, chunkZ, ChunkStatus.FULL, true)
                .whenComplete((result, failure) -> player.getServer().execute(() -> {
                    PENDING_ENTRIES.remove(playerId);
                    if (data.get(playerId) == null) return;
                    if (failure != null || result == null || result.left().isEmpty()) {
                        data.finish(playerId);
                        if (!player.isRemoved() && player.getServer().getPlayerList().getPlayer(playerId) == player) {
                            player.sendSystemMessage(Component.literal("后室入口区块加载失败，请稍后重试。"));
                        }
                        return;
                    }
                    if (player.isRemoved() || player.getServer().getPlayerList().getPlayer(playerId) != player
                            || player.serverLevel() != origin) {
                        data.finish(playerId);
                        return;
                    }
                    ChunkAccess generatedChunk = result.left().orElseThrow();
                    int x = chunkX * 16 + 8;
                    int z = chunkZ * 16 + 8;
                    int roomFloorY = target.getMinBuildHeight() + 1;
                    BlockPos safeFeet = null;
                    double nearest = Double.MAX_VALUE;
                    for (int localX = 0; localX < 16; localX++) {
                        for (int localZ = 0; localZ < 16; localZ++) {
                            BlockPos feet = new BlockPos(chunkX * 16 + localX, roomFloorY + 1, chunkZ * 16 + localZ);
                            if (!generatedChunk.getBlockState(feet).isAir()
                                    || !generatedChunk.getBlockState(feet.above()).isAir()
                                    || !generatedChunk.getBlockState(feet.below()).isSolid()) continue;
                            double distance = feet.distSqr(new BlockPos(x, feet.getY(), z));
                            if (distance < nearest) {
                                nearest = distance;
                                safeFeet = feet;
                            }
                        }
                    }
                    if (safeFeet == null) safeFeet = new BlockPos(x, roomFloorY + 1, z);
                    player.teleportTo(target, safeFeet.getX() + 0.5, safeFeet.getY(), safeFeet.getZ() + 0.5,
                            player.getYRot(), player.getXRot());
                    setAdventureAndStoreMode(player);
                    data.setState(playerId, RunState.ACTIVE);
                    player.sendSystemMessage(Component.literal("本局开始，20 分钟后结算。"));
                    BackroomNetwork.sendTimer(player, Math.max(0L, run.deadlineAt() - System.currentTimeMillis()));
                }));
        return true;
    }

    public static boolean startExtraction(ServerPlayer player, BlockPos pos) {
        if (!isBackroom(player.level()) || !hasActiveRun(player)) {
            player.sendSystemMessage(Component.literal("当前没有可结算的后室本局。"));
            return false;
        }
        Extraction current = EXTRACTIONS.get(player.getUUID());
        if (current != null && current.pos().equals(pos)) return false;
        if (current != null) stopExtractionMusic(player);
        long now = player.level().getGameTime();
        Extraction extraction = new Extraction(pos.immutable(),
                now + BackroomRules.EXTRACTION_TICKS, 100, -1L,
                Math.max(1L, now));
        EXTRACTIONS.put(player.getUUID(), extraction);
        playExtractionMusic(player, pos);
        showExtractionRange(player, pos);
        player.sendSystemMessage(Component.literal(
                "撤离开始：电台音乐播放结束即撤离成功；以电台所在区块为中心的 3×3 区块（48×48 格）为有效范围，离开范围超过 10 秒会取消并重置音乐，需重新开启。"));
        player.displayClientMessage(Component.literal("撤离倒计时：100%"), true);
        playExtractionTick(player);
        return true;
    }

    public static boolean hasActiveRun(ServerPlayer player) {
        BackroomRunData.Run run = BackroomRunData.get(player.serverLevel()).get(player.getUUID());
        return run != null && run.state() == RunState.ACTIVE;
    }

    public static boolean isExtracting(ServerPlayer player) {
        return EXTRACTIONS.containsKey(player.getUUID());
    }

    public static boolean isInExtractionZone(BlockPos station, int blockX, int blockZ) {
        if (station == null) return false;
        int centerChunkX = Math.floorDiv(station.getX(), 16);
        int centerChunkZ = Math.floorDiv(station.getZ(), 16);
        int chunkX = Math.floorDiv(blockX, 16);
        int chunkZ = Math.floorDiv(blockZ, 16);
        return Math.abs(chunkX - centerChunkX) <= BackroomRules.EXTRACTION_CHUNK_RADIUS
                && Math.abs(chunkZ - centerChunkZ) <= BackroomRules.EXTRACTION_CHUNK_RADIUS;
    }

    public static boolean isInExtractionOuterZone(BlockPos station, int blockX, int blockZ) {
        if (!isInExtractionZone(station, blockX, blockZ)) return false;
        int centerChunkX = Math.floorDiv(station.getX(), 16);
        int centerChunkZ = Math.floorDiv(station.getZ(), 16);
        int chunkX = Math.floorDiv(blockX, 16);
        int chunkZ = Math.floorDiv(blockZ, 16);
        return chunkX != centerChunkX || chunkZ != centerChunkZ;
    }

    /**
     * 当前撤离目标。KubeJS 只读取该状态生成挑战门与增援，不参与结算。
     */
    public static BlockPos getExtractionPosition(ServerPlayer player) {
        Extraction extraction = EXTRACTIONS.get(player.getUUID());
        return extraction == null ? null : extraction.pos();
    }

    /**
     * 当前撤离剩余 tick；没有撤离时为 -1。
     */
    public static long getExtractionRemainingTicks(ServerPlayer player) {
        Extraction extraction = EXTRACTIONS.get(player.getUUID());
        if (extraction == null) return -1L;
        return Math.max(0L, extraction.endsAt() - player.level().getGameTime());
    }

    /**
     * 当前撤离已开始的 tick，供 KubeJS 按音乐波段切换刷新阶段。
     */
    public static long getExtractionElapsedTicks(ServerPlayer player) {
        Extraction extraction = EXTRACTIONS.get(player.getUUID());
        if (extraction == null) return -1L;
        long startedAt = extraction.endsAt() - BackroomRules.EXTRACTION_TICKS;
        return Math.max(0L, player.level().getGameTime() - startedAt);
    }

    /**
     * 每次开始或因离台超时重置都会获得新的正整数编号，供 KubeJS 清理并重建门和增援。
     */
    public static long getExtractionAttemptId(ServerPlayer player) {
        Extraction extraction = EXTRACTIONS.get(player.getUUID());
        return extraction == null ? 0L : extraction.attemptId();
    }

    public static void requestFamilyPhotoConsumption(ServerPlayer player) {
        persisted(player).putBoolean(FAMILY_PHOTO_CONSUME_KEY, true);
    }

    public static boolean extractInPlace(ServerPlayer player) {
        if (!isBackroom(player.level()) || !hasActiveRun(player)) {
            player.sendSystemMessage(Component.literal("当前没有可结算的后室本局。"));
            return false;
        }
        BackroomRunData data = BackroomRunData.get(player.serverLevel());
        BackroomRunData.Run run = data.get(player.getUUID());
        if (run == null) return false;
        if (EXTRACTIONS.containsKey(player.getUUID())) stopExtractionMusic(player);
        completeExtraction(player, data, run, "已原地撤离，物品已保留。");
        return true;
    }

    @SubscribeEvent
    public static void playerTick(TickEvent.PlayerTickEvent event) {
        if (event.phase != TickEvent.Phase.END || !(event.player instanceof ServerPlayer player)) return;
        if (persisted(player).getBoolean(FAMILY_PHOTO_CONSUME_KEY)) {
            consumeOneFamilyPhoto(player);
            persisted(player).remove(FAMILY_PHOTO_CONSUME_KEY);
        }
        BackroomRunData data = BackroomRunData.get(player.serverLevel());
        UUID playerId = player.getUUID();
        BackroomRunData.Run run = data.get(playerId);

        if (isBackroom(player.level())) {
            if (run == null) {
                player.sendSystemMessage(Component.literal("未检测到后室本局记录，正在送回主世界。"));
                returnToOverworldSpawn(player);
                return;
            }
            if (run.state() == RunState.ENTERING) {
                data.setState(playerId, RunState.ACTIVE);
                run = data.get(playerId);
            }
            if (run == null || run.state() != RunState.ACTIVE) return;

            if (player.tickCount % 20 == 0) {
                data.trackChunk(playerId, player.chunkPosition());
            }
            if (System.currentTimeMillis() >= run.deadlineAt()) {
                failAndReturn(player, data, run, FailureReason.TIMEOUT, "本局时间已到，携带装备已损失。");
                return;
            }
            if (player.tickCount % 20 == 0) {
                BackroomNetwork.sendTimer(player, Math.max(0L, run.deadlineAt() - System.currentTimeMillis()));
            }
            tickExtraction(player, data, run);
            return;
        }

        if (run != null && run.state() == RunState.ACTIVE) {
            failAndReturn(player, data, run, FailureReason.UNAUTHORIZED_EXIT,
                    "检测到非撤离离开后室，携带装备已损失。");
        }
    }

    private static void tickExtraction(ServerPlayer player, BackroomRunData data, BackroomRunData.Run run) {
        Extraction extraction = EXTRACTIONS.get(player.getUUID());
        if (extraction == null) return;
        long now = player.level().getGameTime();
        boolean outside = !isInExtractionZone(extraction.pos(), player.getBlockX(), player.getBlockZ());
        long outsideSince = extraction.outsideSince();
        if (!outside) {
            outsideSince = -1L;
        } else if (outsideSince < 0L) {
            outsideSince = now;
        } else if (now - outsideSince >= BackroomRules.EXTRACTION_OUTSIDE_GRACE_TICKS) {
            EXTRACTIONS.remove(player.getUUID());
            stopExtractionMusic(player);
            player.sendSystemMessage(Component.literal("离开电台所在 3×3 区块范围超过 10 秒，本次撤离已取消，请重新右键电台开启。"));
            player.displayClientMessage(Component.literal("本次撤离已取消，请重新开启"), true);
            return;
        }
        if (outsideSince != extraction.outsideSince()) {
            extraction = new Extraction(extraction.pos(), extraction.endsAt(), extraction.announcedPercent(),
                    outsideSince, extraction.attemptId());
            EXTRACTIONS.put(player.getUUID(), extraction);
        }
        if (now >= extraction.endsAt()) {
            completeExtraction(player, data, run, "撤离成功，物品已保留。");
            return;
        }
        long remainingTicks = extraction.endsAt() - now;
        int remainingPercent = (int) Math.min(100L,
                Math.max(0L, (remainingTicks * 100L + BackroomRules.EXTRACTION_TICKS - 1L) / BackroomRules.EXTRACTION_TICKS));
        boolean percentDropped = remainingPercent < extraction.announcedPercent();
        boolean secondElapsed = now % 20L == 0L;
        if (percentDropped || secondElapsed) {
            EXTRACTIONS.put(player.getUUID(), new Extraction(extraction.pos(), extraction.endsAt(), remainingPercent,
                    extraction.outsideSince(), extraction.attemptId()));
            String status = "撤离倒计时：" + remainingPercent + "%";
            if (outside && outsideSince >= 0L) {
                long graceRemaining = Math.max(0L,
                        BackroomRules.EXTRACTION_OUTSIDE_GRACE_TICKS - (now - outsideSince));
                long graceSeconds = (graceRemaining + 19L) / 20L;
                status += " · 离开范围：" + graceSeconds + "s 后重置";
            }
            player.displayClientMessage(Component.literal(status), true);
            // 倒计时改为百分比后，仅在每跨过 10% 节点时提示音，避免覆盖电台音乐。
            if (percentDropped && remainingPercent % 10 == 0) playExtractionTick(player);
        }
        if (now % 10L == 0L) {
            showExtractionRange(player, extraction.pos());
        }
    }

    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public static void onDeath(LivingDeathEvent event) {
        if (!(event.getEntity() instanceof ServerPlayer player) || !isBackroom(player.level())) return;
        BackroomRunData data = BackroomRunData.get(player.serverLevel());
        BackroomRunData.Run run = data.get(player.getUUID());
        if (run == null) return;
        markKeepXp(player);
        settleFailure(player, data, run, FailureReason.DEATH, "你在后室中死亡，携带装备已损失。");
    }

    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public static void onLivingDrops(LivingDropsEvent event) {
        if (event.getEntity() instanceof ServerPlayer player && isBackroom(player.level())) {
            event.setCanceled(true);
        }
    }

    @SubscribeEvent
    public static void onLogin(PlayerEvent.PlayerLoggedInEvent event) {
        if (!(event.getEntity() instanceof ServerPlayer player)) return;
        BackroomRunData data = BackroomRunData.get(player.serverLevel());
        UUID playerId = player.getUUID();
        BackroomRunData.Run run = data.get(playerId);
        if (run == null) return;

        if (run.state() == RunState.ENTERING) {
            if (isBackroom(player.level())) {
                data.setState(playerId, RunState.ACTIVE);
                run = data.get(playerId);
            } else {
                data.finish(playerId);
                PENDING_ENTRIES.remove(playerId);
                player.sendSystemMessage(Component.literal("上次进入尚未完成，本局已取消且未损失物品。"));
                return;
            }
        }
        if (run == null) return;
        if (isBackroom(player.level())) {
            if (System.currentTimeMillis() >= run.deadlineAt()) {
                failAndReturn(player, data, run, FailureReason.TIMEOUT, "离线期间本局时间已到，携带装备已损失。");
            } else {
                BackroomNetwork.sendTimer(player, Math.max(0L, run.deadlineAt() - System.currentTimeMillis()));
            }
        } else {
            failAndReturn(player, data, run, FailureReason.UNAUTHORIZED_EXIT,
                    "检测到非撤离离开后室，携带装备已损失。");
        }
    }

    @SubscribeEvent
    public static void onLogout(PlayerEvent.PlayerLoggedOutEvent event) {
        if (event.getEntity() instanceof ServerPlayer player && EXTRACTIONS.containsKey(player.getUUID())) {
            stopExtractionMusic(player);
        }
        EXTRACTIONS.remove(event.getEntity().getUUID());
        if (event.getEntity() instanceof ServerPlayer player && PENDING_ENTRIES.remove(player.getUUID())) {
            BackroomRunData.get(player.serverLevel()).finish(player.getUUID());
        }
    }

    @SubscribeEvent
    public static void onClone(PlayerEvent.Clone event) {
        if (!event.isWasDeath() || !(event.getOriginal() instanceof ServerPlayer original)
                || !(event.getEntity() instanceof ServerPlayer player)) return;
        CompoundTag persisted = persisted(original);
        if (!persisted.getBoolean(KEEP_XP_KEY)) return;
        player.experienceLevel = original.experienceLevel;
        player.experienceProgress = original.experienceProgress;
        player.totalExperience = original.totalExperience;
    }

    @SubscribeEvent
    public static void onRespawn(PlayerEvent.PlayerRespawnEvent event) {
        if (!(event.getEntity() instanceof ServerPlayer player)) return;
        CompoundTag persisted = persisted(player);
        if (persisted.contains(RETURN_MODE_KEY)) {
            try {
                player.setGameMode(GameType.valueOf(persisted.getString(RETURN_MODE_KEY)));
            } catch (IllegalArgumentException ignored) {
            }
            persisted.remove(RETURN_MODE_KEY);
        }
        persisted.remove(KEEP_XP_KEY);
    }

    @SubscribeEvent
    public static void onBreak(BlockEvent.BreakEvent event) {
        if (isBackroom(event.getPlayer().level())) event.setCanceled(true);
    }

    @SubscribeEvent
    public static void onPlace(BlockEvent.EntityPlaceEvent event) {
        if (event.getEntity() != null && isBackroom(event.getEntity().level())) event.setCanceled(true);
    }

    @SubscribeEvent
    public static void onExplosion(ExplosionEvent.Detonate event) {
        if (isBackroom(event.getLevel())) event.getAffectedBlocks().clear();
    }

    @SubscribeEvent
    public static void onMobGriefing(EntityMobGriefingEvent event) {
        if (isBackroom(event.getEntity().level())) event.setResult(Event.Result.DENY);
    }

    @SubscribeEvent
    public static void onFluidSpread(BlockEvent.FluidPlaceBlockEvent event) {
        if (event.getLevel() instanceof Level level && isBackroom(level)) {
            event.setNewState(event.getOriginalState());
        }
    }

    @SubscribeEvent
    public static void onBucketUse(PlayerInteractEvent.RightClickItem event) {
        if (isBackroom(event.getLevel()) && event.getItemStack().getItem() instanceof net.minecraft.world.item.BucketItem) {
            event.setCanceled(true);
            event.setCancellationResult(InteractionResult.FAIL);
        }
    }

    @SubscribeEvent
    public static void onFireIgnition(PlayerInteractEvent.RightClickBlock event) {
        if (isBackroom(event.getLevel())
                && (event.getItemStack().is(net.minecraft.world.item.Items.FLINT_AND_STEEL)
                || event.getItemStack().is(net.minecraft.world.item.Items.FIRE_CHARGE))) {
            event.setCanceled(true);
            event.setCancellationResult(InteractionResult.FAIL);
        }
    }

    @SubscribeEvent
    public static void onNoRunInteract(PlayerInteractEvent.RightClickBlock event) {
        if (event.getEntity() instanceof ServerPlayer player && isBackroom(player.level())
                && BackroomRunData.get(player.serverLevel()).get(player.getUUID()) == null) {
            event.setCanceled(true);
            event.setCancellationResult(InteractionResult.FAIL);
        }
    }

    @SubscribeEvent
    public static void onNoRunUse(PlayerInteractEvent.RightClickItem event) {
        if (event.getEntity() instanceof ServerPlayer player && isBackroom(player.level())
                && BackroomRunData.get(player.serverLevel()).get(player.getUUID()) == null) {
            event.setCanceled(true);
            event.setCancellationResult(InteractionResult.FAIL);
        }
    }

    private static void failAndReturn(ServerPlayer player, BackroomRunData data, BackroomRunData.Run run,
                                      FailureReason reason, String message) {
        settleFailure(player, data, run, reason, message);
        restoreGameMode(player, run);
        returnToOrigin(player, run);
    }

    private static void settleFailure(ServerPlayer player, BackroomRunData data, BackroomRunData.Run run,
                                      FailureReason reason, String message) {
        if (data.get(player.getUUID()) == null) return;
        if (EXTRACTIONS.containsKey(player.getUUID())) stopExtractionMusic(player);
        // 只有后室死亡写快照；keepInventory 开关不改变先快照、再清空的顺序。
        boolean keepInventory = player.level().getGameRules().getBoolean(GameRules.RULE_KEEPINVENTORY);
        if (shouldCaptureRecovery(reason, keepInventory)) captureRecovery(player);
        clearCarriedItems(player);
        finishRun(player, data, run);
        player.sendSystemMessage(Component.literal(message));
    }

    private static boolean shouldCaptureRecovery(FailureReason reason, boolean keepInventory) {
        // keepInventory=true 时仍需快照并清空，避免死亡克隆把物品带回；false 时必须在原版掉落前完成。
        return reason == FailureReason.DEATH;
    }

    private static void finishRun(ServerPlayer player, BackroomRunData data, BackroomRunData.Run run) {
        BackroomRunData.FinishedRun finished = data.finish(player.getUUID());
        PENDING_ENTRIES.remove(player.getUUID());
        EXTRACTIONS.remove(player.getUUID());
        BackroomNetwork.sendTimer(player, -1L);
        player.displayClientMessage(Component.empty(), true);
        queueCleanup(player.getServer(), finished.run() == null ? run : finished.run(), finished.visitedChunks());
    }

    private static void completeExtraction(ServerPlayer player, BackroomRunData data, BackroomRunData.Run run,
                                           String message) {
        EXTRACTIONS.remove(player.getUUID());
        finishRun(player, data, run);
        player.displayClientMessage(Component.empty(), true);
        restoreGameMode(player, run);
        returnToOrigin(player, run);
        player.sendSystemMessage(Component.literal(message));
    }

    private static void queueCleanup(MinecraftServer server, BackroomRunData.Run run, Set<Long> visitedChunks) {
        ServerLevel backroom = server.getLevel(BACKROOM);
        if (backroom == null || run.regionSlot() < 0 || visitedChunks.isEmpty()) return;
        BackroomRegionCleanup.queue(backroom, run.regionSlot(), visitedChunks,
                backroom.getGameTime() + BackroomRules.REGION_CLEANUP_DELAY_TICKS);
    }

    private static void captureRecovery(ServerPlayer player) {
        List<ItemStack> recoverable = new ArrayList<>();
        Inventory inventory = player.getInventory();
        for (int slot = 0; slot < inventory.getContainerSize(); slot++) {
            ItemStack stack = inventory.getItem(slot);
            if (isSnapshotItem(stack)) recoverable.add(stack.copy());
        }
        ItemStack carried = player.containerMenu.getCarried();
        if (isSnapshotItem(carried)) recoverable.add(carried.copy());
        for (ItemStack stack : CuriosCompat.getEquippedStacks(player)) {
            if (isSnapshotItem(stack)) recoverable.add(stack.copy());
        }
        BackroomRecoveryData.get(player.serverLevel()).capture(player.getUUID(), recoverable);
    }

    private static boolean isSnapshotItem(ItemStack stack) {
        if (stack.isEmpty()) return false;
        Item item = stack.getItem();
        return item != ModItems.BACKROOM_ENTRY.get() && item != ModItems.RADIO_CALLER.get()
                && item != ModItems.MEMORY_PHOTO.get();
    }

    private static void clearCarriedItems(ServerPlayer player) {
        Inventory inventory = player.getInventory();
        for (int slot = 0; slot < inventory.getContainerSize(); slot++) {
            ItemStack stack = inventory.getItem(slot);
            if (!isProtectedTool(stack)) inventory.setItem(slot, ItemStack.EMPTY);
        }
        ItemStack carried = player.containerMenu.getCarried();
        if (!isProtectedTool(carried)) player.containerMenu.setCarried(ItemStack.EMPTY);
        CuriosCompat.clearEquipped(player);
    }

    private static boolean isProtectedTool(ItemStack stack) {
        if (stack.isEmpty()) return false;
        Item item = stack.getItem();
        return item == ModItems.BACKROOM_ENTRY.get() || item == ModItems.RADIO_CALLER.get();
    }

    private static void setAdventureAndStoreMode(ServerPlayer player) {
        if (player.isCreative() || player.isSpectator()) return;
        persisted(player).putString(RETURN_MODE_KEY, player.gameMode.getGameModeForPlayer().name());
        player.setGameMode(GameType.ADVENTURE);
    }

    private static void restoreGameMode(ServerPlayer player, BackroomRunData.Run run) {
        CompoundTag persisted = persisted(player);
        String modeName = persisted.contains(RETURN_MODE_KEY) ? persisted.getString(RETURN_MODE_KEY) : run.originGameMode();
        persisted.remove(RETURN_MODE_KEY);
        try {
            player.setGameMode(GameType.valueOf(modeName));
        } catch (IllegalArgumentException ignored) {
        }
    }

    private static void markKeepXp(ServerPlayer player) {
        persisted(player).putBoolean(KEEP_XP_KEY, true);
    }

    private static void consumeOneFamilyPhoto(ServerPlayer player) {
        for (int slot = 0; slot < player.getInventory().getContainerSize(); slot++) {
            ItemStack stack = player.getInventory().getItem(slot);
            if (stack.is(ModItems.FAMILY_PHOTO.get())) {
                stack.shrink(1);
                player.inventoryMenu.broadcastChanges();
                return;
            }
        }
    }

    private static CompoundTag persisted(Player player) {
        CompoundTag root = player.getPersistentData();
        if (!root.contains(PLAYER_PERSISTED, Tag.TAG_COMPOUND)) {
            root.put(PLAYER_PERSISTED, new CompoundTag());
        }
        return root.getCompound(PLAYER_PERSISTED);
    }

    private static void returnToOrigin(ServerPlayer player, BackroomRunData.Run run) {
        MinecraftServer server = player.getServer();
        ServerLevel destination = server.getLevel(ResourceKey.create(Registries.DIMENSION, run.originDimension()));
        if (destination == null) destination = server.overworld();
        player.teleportTo(destination, run.originX(), run.originY(), run.originZ(), run.originYaw(), run.originPitch());
    }

    private static void returnToOverworldSpawn(ServerPlayer player) {
        ServerLevel overworld = player.getServer().overworld();
        BlockPos spawn = overworld.getSharedSpawnPos();
        int surfaceY = overworld.getHeight(net.minecraft.world.level.levelgen.Heightmap.Types.MOTION_BLOCKING_NO_LEAVES,
                spawn.getX(), spawn.getZ());
        player.teleportTo(overworld, spawn.getX() + 0.5, surfaceY, spawn.getZ() + 0.5,
                player.getYRot(), player.getXRot());
    }

    private static void playExtractionTick(ServerPlayer player) {
        player.playNotifySound(SoundEvents.EXPERIENCE_ORB_PICKUP, SoundSource.PLAYERS, 0.6F, 1.0F);
    }

    private static void playExtractionMusic(ServerPlayer player, BlockPos pos) {
        player.serverLevel().playSound(null, pos, ModSounds.EXTRACTION_MUSIC.get(), SoundSource.RECORDS, 1.0F, 1.0F);
    }

    private static void showExtractionRange(ServerPlayer player, BlockPos station) {
        int centerChunkX = Math.floorDiv(station.getX(), 16);
        int centerChunkZ = Math.floorDiv(station.getZ(), 16);
        int radius = BackroomRules.EXTRACTION_CHUNK_RADIUS;
        double minX = (centerChunkX - radius) * 16.0D + 0.08D;
        double maxX = (centerChunkX + radius + 1) * 16.0D - 0.08D;
        double minZ = (centerChunkZ - radius) * 16.0D + 0.08D;
        double maxZ = (centerChunkZ + radius + 1) * 16.0D - 0.08D;
        double y = player.getY() + 0.15D;
        for (double x = minX; x <= maxX + 0.01D; x += 3.0D) {
            sendExtractionRangeParticle(player, x, y, minZ);
            sendExtractionRangeParticle(player, x, y, maxZ);
        }
        for (double z = minZ; z <= maxZ + 0.01D; z += 3.0D) {
            sendExtractionRangeParticle(player, minX, y, z);
            sendExtractionRangeParticle(player, maxX, y, z);
        }
        for (int height = 0; height < 5; height++) {
            double cornerY = y + height * 0.9D;
            sendExtractionRangeParticle(player, minX, cornerY, minZ);
            sendExtractionRangeParticle(player, minX, cornerY, maxZ);
            sendExtractionRangeParticle(player, maxX, cornerY, minZ);
            sendExtractionRangeParticle(player, maxX, cornerY, maxZ);
        }
    }

    private static void sendExtractionRangeParticle(ServerPlayer player, double x, double y, double z) {
        player.serverLevel().sendParticles(player, ParticleTypes.END_ROD, true,
                x, y, z, 1, 0.0D, 0.0D, 0.0D, 0.0D);
    }

    private static void stopExtractionMusic(ServerPlayer player) {
        MinecraftServer server = player.getServer();
        if (server == null) return;
        ClientboundStopSoundPacket packet = new ClientboundStopSoundPacket(
                ModSounds.EXTRACTION_MUSIC_ID, SoundSource.RECORDS);
        for (ServerPlayer listener : server.getPlayerList().getPlayers()) {
            listener.connection.send(packet);
        }
    }
}
