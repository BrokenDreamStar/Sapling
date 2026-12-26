/*
 * This file is part of Sapling, ported from:
 *   - Carpet-Org-Addition (https://github.com/fcsailboat/Carpet-Org-Addition)
 *     Copyright (c) 2024 fcsailboat
 *
 * Licensed under the MIT License (MIT).
 * Permission is hereby granted, free of charge, to any person obtaining a copy
 * of this software and associated documentation files (the "Software"), to deal
 * in the Software without restriction, including without limitation the rights
 * to use, copy, modify, merge, publish, distribute, sublicense, and/or sell
 * copies of the Software, and to permit persons to whom the Software is
 * furnished to do so, subject to the following conditions:
 *
 * The above copyright notice and this permission notice shall be included in
 * all copies or substantial portions of the Software.
 *
 * THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
 * IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
 * FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
 * AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER
 * LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM,
 * OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN
 * THE SOFTWARE.
 */
package org.leavesmc.leaves.bot.item;

import net.minecraft.core.NonNullList;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.projectile.FishingHook;
import net.minecraft.world.item.FishingRodItem;
import net.minecraft.world.item.ItemStack;
import org.jspecify.annotations.Nullable;
import org.leavesmc.leaves.bot.ActionPack;
import org.leavesmc.leaves.bot.BotSettings;
import org.leavesmc.leaves.bot.FakePlayer;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Active automatic fishing action ({@code /player <name> fish}, {@link ActionPack.ActionType#FISH}),
 * ported from Carpet-Org-Addition {@code FishingAction} with Leaves {@code fish} action semantics:
 * <ul>
 *   <li>Automatically equips a usable fishing rod from hotbar, backpack, or (when enabled) shulker boxes,
 *       respecting {@link FakePlayerAutoReplaceTool} low-durability protection.</li>
 *   <li>Retracts snagged hooks (on dry ground or non-item entities) by temporarily swapping away from
 *       the fishing rod so vanilla {@code FishingHook.shouldStopFishing} discards the hook with zero
 *       durability loss, then recasts after {@code 10gt}.</li>
 *   <li>Reels in catches when {@code fishHook.nibble > 0} and automatically recasts after {@code 10gt}.</li>
 * </ul>
 */
public final class FakePlayerAutoFish {

    private static final int RECAST_DELAY_TICKS = 10;

    private static final Map<UUID, Integer> ACTIVE_RECAST_TIMERS = new HashMap<>();

    private FakePlayerAutoFish() {
    }

    /**
     * Executes one tick of {@link ActionPack.ActionType#FISH}, ported from COA {@code FishingAction#tick()}.
     */
    public static boolean executeActiveFish(ServerPlayer player) {
        if (player == null) {
            return false;
        }
        UUID uuid = player.getUUID();
        FishingHook fishHook = player.fishing;

        // 1. COA durability-saving snag guard: if the bobber landed on solid ground or hooked a non-item entity,
        //    temporarily swap the fishing rod out of hand so vanilla FishingHook.shouldStopFishing discards it
        //    with 0 durability loss, then recast after 10gt.
        if (fishHook != null && isSnagged(fishHook)) {
            if (holdsAnyFishingRod(player)) {
                if (!switchAwayFromFishingRod(player)) {
                    InteractionHand hand = findAnyRodHand(player);
                    if (hand != null) {
                        useRod(player, hand);
                    }
                }
                ACTIVE_RECAST_TIMERS.put(uuid, RECAST_DELAY_TICKS);
                return true;
            }
            // Already switched away; wait for FishingHook.tick() -> shouldStopFishing() to discard the hook.
            return false;
        }

        // 2. Ensure the fake player holds a usable fishing rod (auto-picking from inventory / shulker box if needed)
        InteractionHand rodHand = pickFishingRod(player);
        if (rodHand == null) {
            return false;
        }

        // 3. Line not cast: count down recast delay, then cast
        if (fishHook == null) {
            int timer = ACTIVE_RECAST_TIMERS.getOrDefault(uuid, 0);
            if (timer > 0) {
                ACTIVE_RECAST_TIMERS.put(uuid, timer - 1);
                return false;
            }
            ACTIVE_RECAST_TIMERS.remove(uuid);
            return useRod(player, rodHand);
        }

        // 4. Bobber is in water: reel in when a fish bites (nibble > 0) and schedule 10gt recast
        if (fishHook.nibble > 0) {
            boolean reeled = useRod(player, rodHand);
            ACTIVE_RECAST_TIMERS.put(uuid, RECAST_DELAY_TICKS);
            return reeled;
        }

        return false;
    }

    public static void onFishActionStopped(ServerPlayer player) {
        if (player != null) {
            ACTIVE_RECAST_TIMERS.remove(player.getUUID());
        }
    }

    public static void onStopAll(ServerPlayer player) {
        if (player != null) {
            ACTIVE_RECAST_TIMERS.remove(player.getUUID());
        }
    }

    public static void remove(FakePlayer fakePlayer) {
        if (fakePlayer != null) {
            ACTIVE_RECAST_TIMERS.remove(fakePlayer.getUUID());
        }
    }

    public static void clear() {
        ACTIVE_RECAST_TIMERS.clear();
    }

    private static boolean isSnagged(FishingHook fishHook) {
        Entity hooked = fishHook.getHookedIn();
        return fishHook.onGround() || (hooked != null && !(hooked instanceof ItemEntity));
    }

    private static boolean isFishingRod(ItemStack stack) {
        return !stack.isEmpty() && stack.getItem() instanceof FishingRodItem;
    }

    public static boolean isUsableFishingRod(ServerPlayer player, ItemStack stack) {
        if (!isFishingRod(stack)) {
            return false;
        }
        if (player instanceof FakePlayer && FakePlayerAutoReplaceTool.shouldProtectBeforeBreak(stack)) {
            return false;
        }
        return true;
    }

    private static boolean holdsAnyFishingRod(ServerPlayer player) {
        return isFishingRod(player.getMainHandItem()) || isFishingRod(player.getOffhandItem());
    }

    private static @Nullable InteractionHand findAnyRodHand(ServerPlayer player) {
        if (isFishingRod(player.getMainHandItem())) {
            return InteractionHand.MAIN_HAND;
        }
        if (isFishingRod(player.getOffhandItem())) {
            return InteractionHand.OFF_HAND;
        }
        return null;
    }

    private static @Nullable InteractionHand findUsableRodHand(ServerPlayer player) {
        if (isUsableFishingRod(player, player.getMainHandItem())) {
            return InteractionHand.MAIN_HAND;
        }
        if (isUsableFishingRod(player, player.getOffhandItem())) {
            return InteractionHand.OFF_HAND;
        }
        return null;
    }

    /**
     * Ported from COA {@code FishingAction#pickFishingRod()}, adapted for 26.3 {@code Inventory#pickSlot(int, int)},
     * low-durability protection ({@link FakePlayerAutoReplaceTool}), and optional shulker box extraction.
     */
    private static @Nullable InteractionHand pickFishingRod(ServerPlayer player) {
        if (player instanceof FakePlayer fakePlayer) {
            FakePlayerAutoReplaceTool.checkHandBeforeAction(fakePlayer, InteractionHand.MAIN_HAND);
            FakePlayerAutoReplaceTool.checkHandBeforeAction(fakePlayer, InteractionHand.OFF_HAND);
        }

        InteractionHand inHand = findUsableRodHand(player);
        if (inHand != null) {
            return inHand;
        }

        Inventory inventory = player.getInventory();
        NonNullList<ItemStack> items = inventory.getNonEquipmentItems();
        boolean allowShulker = player instanceof FakePlayer && BotSettings.autoReplenishFromShulkerBox();
        List<ItemStack> shulkers = allowShulker ? new ArrayList<>() : List.of();

        for (int i = 0; i < items.size(); i++) {
            ItemStack candidate = items.get(i);
            if (isUsableFishingRod(player, candidate)) {
                if (Inventory.isHotbarSlot(i) && player.actionPack != null) {
                    player.actionPack.setSlot(i + 1);
                } else {
                    inventory.pickSlot(i, inventory.getSelectedSlot());
                    player.detectEquipmentUpdates();
                }
                if (isUsableFishingRod(player, player.getMainHandItem())) {
                    return InteractionHand.MAIN_HAND;
                }
            } else if (allowShulker && FakePlayerShulkerHelper.hasContainer(candidate)) {
                shulkers.add(candidate);
            }
        }

        if (allowShulker && !shulkers.isEmpty() && player instanceof FakePlayer fakePlayer) {
            boolean pulled = FakePlayerShulkerHelper.replenishToolFromShulker(
                fakePlayer,
                EquipmentSlot.MAINHAND,
                shulkers,
                stack -> isUsableFishingRod(fakePlayer, stack)
            );
            if (pulled && isUsableFishingRod(fakePlayer, fakePlayer.getMainHandItem())) {
                fakePlayer.detectEquipmentUpdates();
                return InteractionHand.MAIN_HAND;
            }
        }

        return null;
    }

    /**
     * Ported from COA {@code FishingAction#switchInventory()}: moves any held fishing rod out of
     * mainhand/offhand so vanilla {@code FishingHook.shouldStopFishing} discards a snagged hook cleanly.
     */
    private static boolean switchAwayFromFishingRod(ServerPlayer player) {
        if (isFishingRod(player.getOffhandItem())) {
            ItemStack off = player.getItemInHand(InteractionHand.OFF_HAND);
            player.setItemInHand(InteractionHand.OFF_HAND, player.getItemInHand(InteractionHand.MAIN_HAND));
            player.setItemInHand(InteractionHand.MAIN_HAND, off);
        }
        if (!isFishingRod(player.getMainHandItem()) && !isFishingRod(player.getOffhandItem())) {
            player.detectEquipmentUpdates();
            return true;
        }

        Inventory inventory = player.getInventory();
        NonNullList<ItemStack> items = inventory.getNonEquipmentItems();
        int selected = inventory.getSelectedSlot();
        for (int i = 0; i < items.size(); i++) {
            if (i == selected) {
                continue;
            }
            ItemStack candidate = items.get(i);
            if (isFishingRod(candidate)) {
                continue;
            }
            inventory.pickSlot(i, selected);
            if (!isFishingRod(player.getMainHandItem()) && !isFishingRod(player.getOffhandItem())) {
                player.detectEquipmentUpdates();
                return true;
            }
        }
        return false;
    }

    private static boolean useRod(ServerPlayer player, InteractionHand hand) {
        player.resetLastActionTime();
        ItemStack stack = player.getItemInHand(hand);
        if (!isUsableFishingRod(player, stack)) {
            return false;
        }
        return player.gameMode.useItem(player, player.level(), stack, hand).consumesAction();
    }
}
