package com.servermod.backroomroguelike.session;

import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.minecraftforge.items.IItemHandler;
import net.minecraftforge.items.IItemHandlerModifiable;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;

public final class CuriosCompat {
    private static final String CURIOS_API = "top.theillusivec4.curios.api.CuriosApi";

    private CuriosCompat() {
    }

    public static List<ItemStack> getEquippedStacks(ServerPlayer player) {
        List<ItemStack> items = new ArrayList<>();
        for (IItemHandler handler : getCurioHandlers(player)) {
            for (int slot = 0; slot < handler.getSlots(); slot++) {
                ItemStack stack = handler.getStackInSlot(slot);
                if (!stack.isEmpty()) items.add(stack.copy());
            }
        }
        return items;
    }

    public static void clearEquipped(ServerPlayer player) {
        for (IItemHandler handler : getCurioHandlers(player)) {
            for (int slot = 0; slot < handler.getSlots(); slot++) {
                if (handler instanceof IItemHandlerModifiable modifiable) {
                    modifiable.setStackInSlot(slot, ItemStack.EMPTY);
                } else if (!handler.getStackInSlot(slot).isEmpty()) {
                    handler.extractItem(slot, Integer.MAX_VALUE, false);
                }
            }
        }
    }

    private static List<IItemHandler> getCurioHandlers(ServerPlayer player) {
        List<IItemHandler> handlers = new ArrayList<>();
        try {
            Class<?> api = Class.forName(CURIOS_API);
            Method getInventory = api.getMethod("getCuriosInventory", net.minecraft.world.entity.LivingEntity.class);
            Object lazy = getInventory.invoke(null, player);
            if (lazy == null) return handlers;
            Object resolved = lazy.getClass().getMethod("resolve").invoke(lazy);
            if (!(resolved instanceof Optional<?> optional) || optional.isEmpty()) return handlers;
            Object handler = optional.get();
            Class<?> handlerApi = Class.forName("top.theillusivec4.curios.api.type.capability.ICuriosItemHandler");
            Object curios = handlerApi.getMethod("getCurios").invoke(handler);
            if (!(curios instanceof Map<?, ?> map)) return handlers;
            Class<?> stacksApi = Class.forName("top.theillusivec4.curios.api.type.inventory.ICurioStacksHandler");
            for (Object stacksHandler : map.values()) {
                Object equipped = stacksApi.getMethod("getStacks").invoke(stacksHandler);
                if (equipped instanceof IItemHandler) handlers.add((IItemHandler) equipped);
                Object cosmetic = stacksApi.getMethod("getCosmeticStacks").invoke(stacksHandler);
                if (cosmetic instanceof IItemHandler) handlers.add((IItemHandler) cosmetic);
            }
        } catch (ReflectiveOperationException | LinkageError ignored) {
        }
        return handlers;
    }
}
