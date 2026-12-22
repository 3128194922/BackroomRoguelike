package com.servermod.backroomroguelike.item;

import com.servermod.backroomroguelike.session.BackroomRecoveryData;
import com.servermod.backroomroguelike.session.BackroomRunManager;
import net.minecraft.ChatFormatting;
import net.minecraft.core.particles.ItemParticleOption;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResultHolder;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.level.Level;
import org.jetbrains.annotations.Nullable;

import java.util.List;

public final class MemoryPhotoItem extends Item {
    public MemoryPhotoItem(Properties properties) {
        super(properties);
    }

    @Override
    public InteractionResultHolder<ItemStack> use(Level level, Player player, InteractionHand hand) {
        ItemStack stack = player.getItemInHand(hand);
        if (level.isClientSide) return InteractionResultHolder.sidedSuccess(stack, true);
        if (!(player instanceof ServerPlayer serverPlayer)) return InteractionResultHolder.pass(stack);
        if (BackroomRunManager.isBackroom(level)) {
            serverPlayer.sendSystemMessage(Component.literal("回忆照片只能在后室外使用。"));
            return InteractionResultHolder.fail(stack);
        }
        if (BackroomRunManager.hasActiveRun(serverPlayer)) {
            serverPlayer.sendSystemMessage(Component.literal("本局尚未结算，无法使用回忆照片。"));
            return InteractionResultHolder.fail(stack);
        }
        if (!BackroomRecoveryData.claim(serverPlayer)) {
            serverPlayer.sendSystemMessage(Component.literal("没有可找回的武器装备，或背包空间不足。"));
            return InteractionResultHolder.fail(stack);
        }
        ItemStack brokenPhoto = stack.copy();
        stack.shrink(1);
        level.playSound(null, player.blockPosition(), SoundEvents.ITEM_BREAK, SoundSource.PLAYERS, 1.0F, 1.0F);
        if (level instanceof ServerLevel serverLevel) {
            serverLevel.sendParticles(new ItemParticleOption(ParticleTypes.ITEM, brokenPhoto),
                    player.getX(), player.getY() + 0.6D, player.getZ(),
                    12, 0.25D, 0.25D, 0.25D, 0.05D);
        }
        serverPlayer.sendSystemMessage(Component.literal("回忆照片已生效，最后一次失败的武器装备已找回。"));
        return InteractionResultHolder.consume(stack);
    }

    @Override
    public void appendHoverText(ItemStack stack, @Nullable Level level, List<Component> tooltip, TooltipFlag flag) {
        tooltip.add(Component.literal("一次性物品：找回最后一次合法失败丢失的武器装备").withStyle(ChatFormatting.GRAY));
        tooltip.add(Component.literal("使用成功后照片会销毁").withStyle(ChatFormatting.DARK_GRAY));
        tooltip.add(Component.literal("只能在后室外使用").withStyle(ChatFormatting.DARK_GRAY));
    }
}
