package com.servermod.backroomroguelike.item;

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

public final class FamilyPhotoItem extends Item {
    public FamilyPhotoItem(Properties properties) {
        super(properties);
    }

    @Override
    public InteractionResultHolder<ItemStack> use(Level level, Player player, InteractionHand hand) {
        ItemStack stack = player.getItemInHand(hand);
        if (level.isClientSide) return InteractionResultHolder.sidedSuccess(stack, true);
        if (!(player instanceof ServerPlayer serverPlayer)) return InteractionResultHolder.pass(stack);
        if (!BackroomRunManager.isBackroom(level)) {
            serverPlayer.sendSystemMessage(Component.literal("全家福只能在后室内使用。"));
            return InteractionResultHolder.fail(stack);
        }
        if (!BackroomRunManager.hasActiveRun(serverPlayer)) {
            serverPlayer.sendSystemMessage(Component.literal("当前没有可结算的后室本局。"));
            return InteractionResultHolder.fail(stack);
        }
        ItemStack brokenPhoto = stack.copy();
        if (!BackroomRunManager.extractInPlace(serverPlayer)) return InteractionResultHolder.fail(stack);
        ServerPlayer current = serverPlayer.getServer().getPlayerList().getPlayer(serverPlayer.getUUID());
        if (current == null) current = serverPlayer;
        BackroomRunManager.requestFamilyPhotoConsumption(current);
        if (current.level() instanceof ServerLevel serverLevel) {
            serverLevel.playSound(null, current.blockPosition(), SoundEvents.ITEM_BREAK, SoundSource.PLAYERS, 1.0F, 1.0F);
            serverLevel.sendParticles(new ItemParticleOption(ParticleTypes.ITEM, brokenPhoto),
                    current.getX(), current.getY() + 0.6D, current.getZ(),
                    12, 0.25D, 0.25D, 0.25D, 0.05D);
        }
        return InteractionResultHolder.consume(stack);
    }

    @Override
    public void appendHoverText(ItemStack stack, @Nullable Level level, List<Component> tooltip, TooltipFlag flag) {
        tooltip.add(Component.literal("在后室中右键：立即原地撤离并保留物品").withStyle(ChatFormatting.GRAY));
        tooltip.add(Component.literal("使用后消耗").withStyle(ChatFormatting.DARK_GRAY));
    }
}
