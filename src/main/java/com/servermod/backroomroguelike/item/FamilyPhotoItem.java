package com.servermod.backroomroguelike.item;

import com.servermod.backroomroguelike.session.BackroomRunManager;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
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
        if (!BackroomRunManager.extractInPlace(serverPlayer)) return InteractionResultHolder.fail(stack);
        stack.shrink(1);
        level.playSound(null, player.blockPosition(), SoundEvents.ENDERMAN_TELEPORT, SoundSource.PLAYERS, 1.0F, 1.0F);
        return InteractionResultHolder.consume(stack);
    }

    @Override
    public void appendHoverText(ItemStack stack, @Nullable Level level, List<Component> tooltip, TooltipFlag flag) {
        tooltip.add(Component.literal("在后室中右键：立即原地撤离并保留物品").withStyle(ChatFormatting.GRAY));
        tooltip.add(Component.literal("使用后消耗").withStyle(ChatFormatting.DARK_GRAY));
    }
}
