/*
 * This file is part of Sapling, ported from:
 *   - Gugle Carpet Addition (https://github.com/Gu-ZT/gugle-carpet-addition)
 *     Copyright (c) 2022 Gugle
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
import net.minecraft.util.Prediction;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemStack;
import org.leavesmc.leaves.bot.BotSettings;
import org.leavesmc.leaves.bot.FakePlayer;

import java.util.ArrayList;
import java.util.List;

/**
 * Automatic hand-item replenishment for {@link FakePlayer}s, combining:
 * <ul>
 *   <li>GCA's pre-use stack top-up ({@link #onBeforeUse}): when the held stack drops to
 *       {@code <= maxStackSize / 8} and {@code maxStackSize / 2 > maxStackSize / 8}, adds up to
 *       {@code maxStackSize / 2} matching items from the 36-slot backpack (or shulker boxes if enabled).</li>
 *   <li>COA's post-use / post-consume empty-hand and remainder replenishment ({@link #onAfterUseOrConsume}):
 *       restocks items that could not be topped up pre-use, such as unstackable items ({@code maxStackSize == 1},
 *       e.g. water/lava buckets, potions, stews, totems) or depleted single-item stacks, stowing any remainder
 *       item (e.g. empty bucket, bowl, glass bottle) back into the backpack.</li>
 * </ul>
 */
public final class FakePlayerAutoReplenish {

    private FakePlayerAutoReplenish() {
    }

    /**
     * GCA pre-use replenishment hook: tops up stackable items before use when count {@code <= maxStackSize / 8}.
     */
    public static void onBeforeUse(FakePlayer fakePlayer, InteractionHand hand) {
        if (fakePlayer == null || hand == null || !BotSettings.autoReplenish()) {
            return;
        }

        ItemStack handItem = fakePlayer.getItemInHand(hand);
        if (handItem.isEmpty()) {
            return;
        }

        int maxStackSize = handItem.getMaxStackSize();
        int base = maxStackSize / 8;
        if (handItem.getCount() > base) {
            return;
        }
        int half = maxStackSize / 2;
        if (half <= base) {
            return;
        }

        int maxTransfer = Math.min(half, maxStackSize - handItem.getCount());
        if (maxTransfer <= 0) {
            return;
        }

        if (replenishExistingStack(fakePlayer, handItem, maxTransfer)) {
            fakePlayer.detectEquipmentUpdates();
        }
    }

    /**
     * COA post-use / post-consume replenishment hook: restocks {@code hand} when an action or consumption
     * emptied the hand or transformed the held item into a remainder (e.g. {@code BUCKET}, {@code BOWL},
     * {@code GLASS_BOTTLE}). Damageable tools/armor are ignored here and handled by {@link FakePlayerAutoReplaceTool}.
     */
    public static void onAfterUseOrConsume(FakePlayer fakePlayer, InteractionHand hand, ItemStack beforeUseCopy) {
        if (fakePlayer == null || hand == null || beforeUseCopy == null) {
            return;
        }
        if (!BotSettings.autoReplenish() || beforeUseCopy.isEmpty() || beforeUseCopy.isDamageableItem()) {
            return;
        }

        ItemStack current = fakePlayer.getItemInHand(hand);
        if (current.isEmpty()) {
            ItemStack replacement = extractReplacementStack(fakePlayer, hand, beforeUseCopy);
            if (!replacement.isEmpty()) {
                fakePlayer.setItemInHand(hand, replacement);
                fakePlayer.detectEquipmentUpdates();
            }
            return;
        }

        if (!ItemStack.isSameItemSameComponents(beforeUseCopy, current)) {
            ItemStack remainder = current.copy();
            ItemStack replacement = extractReplacementStack(fakePlayer, hand, beforeUseCopy);
            if (!replacement.isEmpty()) {
                fakePlayer.setItemInHand(hand, replacement);
                fakePlayer.getInventory().add(remainder);
                if (!remainder.isEmpty()) {
                    ItemEntity dropped = fakePlayer.drop(remainder, false, Prediction.PREDICTED);
                    if (dropped != null) {
                        dropped.setNoPickUpDelay();
                        dropped.setTarget(fakePlayer.getUUID());
                    }
                }
                fakePlayer.detectEquipmentUpdates();
            }
        }
    }

    private static boolean replenishExistingStack(FakePlayer player, ItemStack handItem, int maxCount) {
        NonNullList<ItemStack> backpackItems = player.getInventory().getNonEquipmentItems();
        boolean allowShulker = BotSettings.autoReplenishFromShulkerBox();
        List<ItemStack> shulkerItems = allowShulker ? new ArrayList<>() : List.of();

        for (int i = 0; i < backpackItems.size(); i++) {
            ItemStack eachItem = backpackItems.get(i);
            if (eachItem.isEmpty() || eachItem == handItem) {
                continue;
            }
            if (ItemStack.isSameItemSameComponents(eachItem, handItem)) {
                int transferred;
                if (eachItem.getCount() > maxCount) {
                    eachItem.shrink(maxCount);
                    transferred = maxCount;
                } else {
                    transferred = eachItem.getCount();
                    backpackItems.set(i, ItemStack.EMPTY);
                }
                handItem.grow(transferred);
                return true;
            } else if (allowShulker && FakePlayerShulkerHelper.hasContainer(eachItem)) {
                shulkerItems.add(eachItem);
            }
        }

        if (allowShulker && !shulkerItems.isEmpty()) {
            int picked = FakePlayerShulkerHelper.pickItemFromShulker(player, handItem, shulkerItems, maxCount);
            if (picked > 0) {
                handItem.grow(picked);
                return true;
            }
        }
        return false;
    }

    private static ItemStack extractReplacementStack(FakePlayer player, InteractionHand hand, ItemStack template) {
        Inventory inventory = player.getInventory();
        NonNullList<ItemStack> backpackItems = inventory.getNonEquipmentItems();
        int selectedSlot = inventory.getSelectedSlot();
        int maxCount = Math.max(1, template.getMaxStackSize());
        boolean allowShulker = BotSettings.autoReplenishFromShulkerBox();
        List<ItemStack> shulkerItems = allowShulker ? new ArrayList<>() : List.of();

        for (int i = 0; i < backpackItems.size(); i++) {
            if (hand == InteractionHand.MAIN_HAND && i == selectedSlot) {
                continue;
            }
            ItemStack candidate = backpackItems.get(i);
            if (candidate.isEmpty()) {
                continue;
            }
            if (ItemStack.isSameItemSameComponents(template, candidate)) {
                ItemStack extracted = candidate.split(maxCount);
                if (candidate.isEmpty()) {
                    backpackItems.set(i, ItemStack.EMPTY);
                }
                return extracted;
            } else if (allowShulker && FakePlayerShulkerHelper.hasContainer(candidate)) {
                shulkerItems.add(candidate);
            }
        }

        if (allowShulker && !shulkerItems.isEmpty()) {
            return FakePlayerShulkerHelper.extractStackFromShulker(
                player,
                shulkerItems,
                candidate -> ItemStack.isSameItemSameComponents(template, candidate),
                maxCount
            );
        }
        return ItemStack.EMPTY;
    }
}
