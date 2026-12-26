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

import net.minecraft.core.component.DataComponents;
import net.minecraft.util.Prediction;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.ItemContainerContents;

import java.util.List;
import java.util.function.Predicate;
import java.util.stream.Collectors;

/**
 * Helper for extracting restock items and replacement tools from shulker boxes
 * (and other {@link DataComponents#CONTAINER} items) in a fake player's inventory.
 * <p>
 * Safely handles stacked shulker boxes ({@code count > 1}) by splitting off a single
 * container item, updating its {@link DataComponents#CONTAINER}, and inserting it back
 * into the player's inventory (or dropping it at the player's feet with zero pickup
 * delay targeted to the player if the inventory is full).
 */
public final class FakePlayerShulkerHelper {

    private FakePlayerShulkerHelper() {
    }

    public static boolean hasContainer(ItemStack stack) {
        return !stack.isEmpty() && stack.has(DataComponents.CONTAINER);
    }

    /**
     * Extracts up to {@code maxCount} items matching {@link ItemStack#isSameItemSameComponents(ItemStack, ItemStack)}
     * with {@code templateItem} from the first matching stack inside {@code shulkerItems}, updating the shulker box's
     * {@link DataComponents#CONTAINER}.
     *
     * @return the number of items extracted ({@code 0} if none matched)
     */
    public static int pickItemFromShulker(Player player, ItemStack templateItem, List<ItemStack> shulkerItems, int maxCount) {
        if (maxCount <= 0 || templateItem.isEmpty() || shulkerItems.isEmpty()) {
            return 0;
        }

        for (ItemStack shulkerBox : shulkerItems) {
            if (shulkerBox.isEmpty()) {
                continue;
            }
            ItemContainerContents contents = shulkerBox.get(DataComponents.CONTAINER);
            if (contents == null || contents == ItemContainerContents.EMPTY) {
                continue;
            }

            List<ItemStack> list = contents.itemCopies().collect(Collectors.toList());
            for (int index = 0; index < list.size(); index++) {
                ItemStack stack = list.get(index);
                if (stack.isEmpty() || !ItemStack.isSameItemSameComponents(templateItem, stack)) {
                    continue;
                }

                int picked;
                if (stack.getCount() > maxCount) {
                    stack.shrink(maxCount);
                    picked = maxCount;
                } else {
                    picked = stack.getCount();
                    list.set(index, ItemStack.EMPTY);
                }

                updateShulkerBoxContainer(player, shulkerBox, list);
                return picked;
            }
        }
        return 0;
    }

    /**
     * Extracts up to {@code maxCount} items from the first stack matching {@code predicate} inside
     * {@code shulkerItems}, updates the shulker box's {@link DataComponents#CONTAINER}, and returns
     * the extracted {@link ItemStack} (or {@link ItemStack#EMPTY} if none matched).
     */
    public static ItemStack extractStackFromShulker(
        Player player,
        List<ItemStack> shulkerItems,
        Predicate<ItemStack> predicate,
        int maxCount
    ) {
        if (maxCount <= 0 || shulkerItems.isEmpty()) {
            return ItemStack.EMPTY;
        }

        for (ItemStack shulkerBox : shulkerItems) {
            if (shulkerBox.isEmpty()) {
                continue;
            }
            ItemContainerContents contents = shulkerBox.get(DataComponents.CONTAINER);
            if (contents == null || contents == ItemContainerContents.EMPTY) {
                continue;
            }

            List<ItemStack> list = contents.itemCopies().collect(Collectors.toList());
            for (int index = 0; index < list.size(); index++) {
                ItemStack stack = list.get(index);
                if (stack.isEmpty() || !predicate.test(stack)) {
                    continue;
                }

                ItemStack extracted = stack.split(maxCount);
                if (stack.isEmpty()) {
                    list.set(index, ItemStack.EMPTY);
                }
                updateShulkerBoxContainer(player, shulkerBox, list);
                return extracted;
            }
        }
        return ItemStack.EMPTY;
    }

    /**
     * Swaps {@code player.getItemBySlot(slot)} with the first tool matching {@code predicate}
     * inside {@code shulkerItems} and updates the shulker box's {@link DataComponents#CONTAINER}.
     */
    public static boolean replenishToolFromShulker(
        Player player,
        EquipmentSlot slot,
        List<ItemStack> shulkerItems,
        Predicate<ItemStack> predicate
    ) {
        if (shulkerItems.isEmpty()) {
            return false;
        }

        for (ItemStack shulkerBox : shulkerItems) {
            if (shulkerBox.isEmpty()) {
                continue;
            }
            ItemContainerContents contents = shulkerBox.get(DataComponents.CONTAINER);
            if (contents == null || contents == ItemContainerContents.EMPTY) {
                continue;
            }

            List<ItemStack> list = contents.itemCopies().collect(Collectors.toList());
            for (int index = 0; index < list.size(); index++) {
                ItemStack item = list.get(index);
                if (!item.isEmpty() && predicate.test(item)) {
                    ItemStack itemBySlot = player.getItemBySlot(slot);
                    ItemStack replacement = item.copy();
                    list.set(index, itemBySlot.isEmpty() ? ItemStack.EMPTY : itemBySlot.copy());
                    player.setItemSlot(slot, replacement);
                    updateShulkerBoxContainer(player, shulkerBox, list);
                    return true;
                }
            }
        }
        return false;
    }

    private static void updateShulkerBoxContainer(Player player, ItemStack shulkerBox, List<ItemStack> items) {
        ItemContainerContents container = items.stream().allMatch(ItemStack::isEmpty)
            ? ItemContainerContents.EMPTY
            : ItemContainerContents.fromItems(items);

        if (shulkerBox.getCount() == 1) {
            shulkerBox.set(DataComponents.CONTAINER, container);
            return;
        }

        if (shulkerBox.getCount() > 1) {
            ItemStack newShulker = shulkerBox.copyWithCount(1);
            shulkerBox.shrink(1);
            newShulker.set(DataComponents.CONTAINER, container);
            if (!player.addItem(newShulker) && !newShulker.isEmpty()) {
                ItemEntity itemEntity = player.drop(newShulker, false, Prediction.PREDICTED);
                if (itemEntity != null) {
                    itemEntity.setNoPickUpDelay();
                    itemEntity.setTarget(player.getUUID());
                }
            }
        }
    }
}
