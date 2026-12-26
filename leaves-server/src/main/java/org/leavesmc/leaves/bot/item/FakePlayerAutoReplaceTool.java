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

import net.minecraft.core.Holder;
import net.minecraft.core.NonNullList;
import net.minecraft.core.component.DataComponents;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.enchantment.Enchantment;
import net.minecraft.world.item.enchantment.EnchantmentEffectComponents;
import net.minecraft.world.item.enchantment.ItemEnchantments;
import org.leavesmc.leaves.bot.ActionPack;
import org.leavesmc.leaves.bot.BotSettings;
import org.leavesmc.leaves.bot.FakePlayer;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Predicate;

/**
 * Automatic tool replacement and low-durability protection for {@link FakePlayer}s,
 * ported from GCA {@code FakePlayerAutoReplaceTool} combined with COA / Leaves
 * low-durability stow/protect fallback.
 *
 * <p>Modes from {@link BotSettings#autoReplaceTool()}:
 * <ul>
 *   <li>{@code "false"}: disabled.</li>
 *   <li>{@code "true"}: Mending tools ({@link #hasMendingEnchant(ItemStack)}) are protected
 *       at remaining durability {@code <= 10}; non-Mending tools are used until broken
 *       and then replaced.</li>
 *   <li>{@code "keep"}: ALL damageable tools are protected at remaining durability {@code <= 10}
 *       (and also replaced if broken).</li>
 * </ul>
 */
public final class FakePlayerAutoReplaceTool {

    public static final int LOW_DURABILITY_THRESHOLD = 10;

    private static final Map<UUID, EnumMap<EquipmentSlot, Item>> PENDING_REPLACEMENTS = new HashMap<>();

    private FakePlayerAutoReplaceTool() {
    }

    /**
     * Checks whether {@code stack} carries any enchantment with the
     * {@link EnchantmentEffectComponents#REPAIR_WITH_XP} effect (Mending).
     */
    public static boolean hasMendingEnchant(ItemStack stack) {
        if (stack.isEmpty()) {
            return false;
        }
        ItemEnchantments enchantments = stack.getOrDefault(DataComponents.ENCHANTMENTS, ItemEnchantments.EMPTY);
        for (Holder<Enchantment> key : enchantments.keySet()) {
            if (key.value().effects().has(EnchantmentEffectComponents.REPAIR_WITH_XP)) {
                return true;
            }
        }
        return false;
    }

    /**
     * Returns {@code true} if {@code stack} is a damageable item at remaining durability {@code <= 10}
     * that must be protected from breaking under the active {@link BotSettings#autoReplaceTool()} mode.
     */
    public static boolean shouldProtectBeforeBreak(ItemStack stack) {
        if (stack.isEmpty() || !stack.isDamageableItem()) {
            return false;
        }
        String mode = BotSettings.autoReplaceTool();
        boolean protectMode = "keep".equals(mode) || ("true".equals(mode) && hasMendingEnchant(stack));
        return protectMode && (stack.getMaxDamage() - stack.getDamageValue() <= LOW_DURABILITY_THRESHOLD);
    }

    /**
     * Called after {@code ItemStack.hurtAndBreak} damages an item on a {@link FakePlayer}.
     * Queues replacement/stowing for the start of the fake player's next tick if the item
     * broke or reached the low-durability protection threshold.
     */
    public static void onItemHurtAndBreak(FakePlayer fakePlayer, Item damagedItemType, EquipmentSlot slot) {
        if (fakePlayer == null || damagedItemType == null || damagedItemType == Items.AIR || slot == null) {
            return;
        }
        if (!BotSettings.isAutoReplaceToolEnabled()) {
            return;
        }

        ItemStack current = fakePlayer.getItemBySlot(slot);
        if (current.isEmpty() || shouldProtectBeforeBreak(current)) {
            PENDING_REPLACEMENTS
                .computeIfAbsent(fakePlayer.getUUID(), k -> new EnumMap<>(EquipmentSlot.class))
                .put(slot, damagedItemType);
        }
    }

    /**
     * Proactive pre-action guard: if a player hands a {@code <= 10} durability protected tool
     * directly to a {@link FakePlayer}, immediately replaces or stows it before the action executes.
     */
    public static void checkHandBeforeAction(FakePlayer fakePlayer, InteractionHand hand) {
        if (fakePlayer == null || hand == null || !BotSettings.isAutoReplaceToolEnabled()) {
            return;
        }
        ItemStack stack = fakePlayer.getItemInHand(hand);
        if (shouldProtectBeforeBreak(stack)) {
            replaceOrStowTool(fakePlayer, hand.asEquipmentSlot(), stack.getItem());
        }
    }

    /**
     * Called at the start of {@link FakePlayer#tick()}. Processes any queued tool replacements
     * and proactively checks {@link EquipmentSlot#MAINHAND} and {@link EquipmentSlot#OFFHAND}.
     */
    public static void tick(FakePlayer fakePlayer) {
        if (fakePlayer == null) {
            return;
        }
        EnumMap<EquipmentSlot, Item> queued = PENDING_REPLACEMENTS.remove(fakePlayer.getUUID());
        if (!BotSettings.isAutoReplaceToolEnabled()) {
            return;
        }

        if (queued != null) {
            for (Map.Entry<EquipmentSlot, Item> entry : queued.entrySet()) {
                replaceOrStowTool(fakePlayer, entry.getKey(), entry.getValue());
            }
        }

        ItemStack mainHand = fakePlayer.getMainHandItem();
        if (shouldProtectBeforeBreak(mainHand)) {
            replaceOrStowTool(fakePlayer, EquipmentSlot.MAINHAND, mainHand.getItem());
        }

        ItemStack offHand = fakePlayer.getOffhandItem();
        if (shouldProtectBeforeBreak(offHand)) {
            replaceOrStowTool(fakePlayer, EquipmentSlot.OFFHAND, offHand.getItem());
        }
    }

    /**
     * Attempts to replace the broken or low-durability tool in {@code slot} with a healthy
     * {@code targetItem} from the 36-slot backpack (or shulker boxes if enabled). If no
     * replacement exists and the current item in {@code slot} requires protection
     * ({@link #shouldProtectBeforeBreak(ItemStack)}), stows it into an empty backpack/hotbar
     * slot, switches to a safe hotbar slot, or halts {@code ATTACK}/{@code USE} on
     * {@link FakePlayer#actionPack} so the protected tool cannot break.
     */
    public static boolean replaceOrStowTool(FakePlayer fakePlayer, EquipmentSlot slot, Item targetItem) {
        if (fakePlayer == null || slot == null || targetItem == null || targetItem == Items.AIR) {
            return false;
        }
        if (!BotSettings.isAutoReplaceToolEnabled()) {
            return false;
        }

        String mode = BotSettings.autoReplaceTool();
        boolean keepMode = "keep".equals(mode);
        Predicate<ItemStack> predicate = candidate -> !candidate.isEmpty()
            && candidate.is(targetItem)
            && (!candidate.isDamageableItem()
                || candidate.getMaxDamage() - candidate.getDamageValue() > LOW_DURABILITY_THRESHOLD
                || (!keepMode && !hasMendingEnchant(candidate)));

        ItemStack currentInSlot = fakePlayer.getItemBySlot(slot);
        if (!currentInSlot.isEmpty() && predicate.test(currentInSlot)) {
            return true;
        }

        Inventory inventory = fakePlayer.getInventory();
        NonNullList<ItemStack> items = inventory.getNonEquipmentItems();
        int selectedSlot = inventory.getSelectedSlot();
        boolean allowShulker = BotSettings.autoReplenishFromShulkerBox();
        List<ItemStack> shulkerItems = allowShulker ? new ArrayList<>() : List.of();

        // 1. Search 36-slot non-equipment inventory (0..35, skipping selectedSlot for MAINHAND)
        for (int i = 0; i < items.size(); i++) {
            if (slot == EquipmentSlot.MAINHAND && i == selectedSlot) {
                continue;
            }
            ItemStack candidate = items.get(i);
            if (candidate.isEmpty()) {
                continue;
            }
            if (predicate.test(candidate)) {
                ItemStack previous = fakePlayer.getItemBySlot(slot);
                ItemStack replacement = candidate.copy();
                items.set(i, previous.isEmpty() ? ItemStack.EMPTY : previous.copy());
                fakePlayer.setItemSlot(slot, replacement);
                fakePlayer.detectEquipmentUpdates();
                return true;
            } else if (allowShulker && FakePlayerShulkerHelper.hasContainer(candidate)) {
                shulkerItems.add(candidate);
            }
        }

        // 2. Search shulker boxes in inventory if enabled
        if (allowShulker && !shulkerItems.isEmpty()
            && FakePlayerShulkerHelper.replenishToolFromShulker(fakePlayer, slot, shulkerItems, predicate)) {
            fakePlayer.detectEquipmentUpdates();
            return true;
        }

        // 3. Stow / Protect Fallback ("低耐久自动换新/收起")
        ItemStack fragileTool = fakePlayer.getItemBySlot(slot);
        if (!fragileTool.isEmpty() && shouldProtectBeforeBreak(fragileTool)) {
            // 3a. Move fragile tool into an empty slot (9..35 main backpack first, then 0..8 hotbar excluding selectedSlot)
            int emptySlot = findEmptyStowSlot(items, selectedSlot);
            if (emptySlot != -1) {
                ItemStack stowed = fragileTool.copy();
                fakePlayer.setItemSlot(slot, ItemStack.EMPTY);
                items.set(emptySlot, stowed);
                fakePlayer.detectEquipmentUpdates();
                return true;
            }

            // 3b. All 36 slots are full; if MAINHAND, switch hotbar to a slot not holding a protected fragile tool
            if (slot == EquipmentSlot.MAINHAND) {
                for (int h = 0; h < Inventory.SELECTION_SIZE; h++) {
                    if (h != selectedSlot && !shouldProtectBeforeBreak(items.get(h))) {
                        fakePlayer.actionPack.setSlot(h + 1);
                        fakePlayer.detectEquipmentUpdates();
                        return true;
                    }
                }
            }

            // 3c. Every hotbar slot holds a protected <= 10 tool (or OFFHAND has nowhere to stow) and backpack is full:
            // halt ATTACK and USE so the protected tool cannot be broken
            if (slot.getType() == EquipmentSlot.Type.HAND && fakePlayer.actionPack != null) {
                Map<ActionPack.ActionType, ActionPack.Action> active = fakePlayer.actionPack.getActions();
                if (active.containsKey(ActionPack.ActionType.ATTACK)) {
                    fakePlayer.actionPack.start(ActionPack.ActionType.ATTACK, null);
                }
                if (active.containsKey(ActionPack.ActionType.USE)) {
                    fakePlayer.actionPack.start(ActionPack.ActionType.USE, null);
                }
                fakePlayer.stopUsingItem();
            }
        }

        return false;
    }

    private static int findEmptyStowSlot(NonNullList<ItemStack> items, int selectedSlot) {
        for (int i = Inventory.SELECTION_SIZE; i < items.size(); i++) {
            if (items.get(i).isEmpty()) {
                return i;
            }
        }
        for (int h = 0; h < Inventory.SELECTION_SIZE && h < items.size(); h++) {
            if (h != selectedSlot && items.get(h).isEmpty()) {
                return h;
            }
        }
        return -1;
    }

    /**
     * Removes any pending tool replacement entry when a {@link FakePlayer} disconnects.
     */
    public static void remove(FakePlayer fakePlayer) {
        if (fakePlayer != null) {
            PENDING_REPLACEMENTS.remove(fakePlayer.getUUID());
        }
    }

    /**
     * Clears all pending tool replacement entries (e.g. on server shutdown or bot subsystem disable).
     */
    public static void clear() {
        PENDING_REPLACEMENTS.clear();
    }
}
