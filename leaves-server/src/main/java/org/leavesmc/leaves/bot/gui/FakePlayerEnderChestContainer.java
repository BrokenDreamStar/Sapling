/*
 * This file is part of Sapling, licensed under the MIT License (ported code).
 *
 * Ported from:
 * - Gugle Carpet Addition (GCA): https://github.com/Gu-ZT/gugle-carpet-addition
 *   Copyright (c) 2022 Gugle (MIT License)
 * - Carpet Org Addition (COA): https://github.com/fcsailboat/Carpet-Org-Addition
 *   Copyright (c) 2024 fcsailboat (MIT License)
 *
 * Permission is hereby granted, free of charge, to any person obtaining a copy
 * of this software and associated documentation files (the "Software"), to deal
 * in the Software without restriction, including without limitation the rights
 * to use, copy, modify, merge, publish, distribute, sublicense, and/or sell
 * copies of the Software, and to permit persons to whom the Software is
 * furnished to do so, subject to the following conditions:
 *
 * The above copyright notice and this permission notice shall be included in all
 * copies or substantial portions of the Software.
 *
 * THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
 * IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
 * FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
 * AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER
 * LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM,
 * OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE
 * SOFTWARE.
 */
package org.leavesmc.leaves.bot.gui;

import net.minecraft.core.NonNullList;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Container;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import org.bukkit.Location;
import org.bukkit.craftbukkit.entity.CraftHumanEntity;
import org.bukkit.entity.HumanEntity;
import org.bukkit.inventory.InventoryHolder;
import org.jspecify.annotations.Nullable;
import org.leavesmc.leaves.bot.ActionPack;
import org.leavesmc.leaves.bot.ActionPack.Action;
import org.leavesmc.leaves.bot.ActionPack.ActionType;
import org.leavesmc.leaves.bot.ControllerRegistry;
import org.leavesmc.leaves.bot.ControllerRegistry.ControllerSlot;
import org.leavesmc.leaves.bot.FakePlayer;
import org.leavesmc.leaves.bot.Messenger;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * 54-slot GCA fake-player Extra Controller Panel & Ender Chest container.
 * Exposed as a 6-row menu when ender chest access is permitted, or as a 3-row menu
 * exposing only controller slots {@code 0..26} when only the extra controller panel is opened.
 *
 * <p>Slot layout:
 * <ul>
 *   <li>{@code 0}: Sneak toggle (unless overridden by {@code /bot controller} slot {@code 1})</li>
 *   <li>{@code 1}: Continuous Jump toggle (unless overridden by {@code /bot controller} slot {@code 2})</li>
 *   <li>{@code 2..25}: Custom {@code /bot controller} button ({@code slot + 1}) or disabled placeholder</li>
 *   <li>{@code 26}: Quit / Kill fake player (unless overridden by {@code /bot controller} slot {@code 27})</li>
 *   <li>{@code 27..53}: Fake player's Ender Chest slots {@code 0..26}</li>
 * </ul>
 */
public final class FakePlayerEnderChestContainer implements Container {

    public static final int CONTAINER_SIZE = 54;
    public static final int BUTTON_SLOT_COUNT = 27;

    private final ServerPlayer player;
    private final ActionPack ap;
    private final List<HumanEntity> viewers = new ArrayList<>();
    private int maxStack = Container.MAX_STACK;

    private String builtLangTag = "";
    private ItemStack sneakOnStack = ItemStack.EMPTY;
    private ItemStack sneakOffStack = ItemStack.EMPTY;
    private ItemStack jumpOnStack = ItemStack.EMPTY;
    private ItemStack jumpOffStack = ItemStack.EMPTY;
    private ItemStack quitStack = ItemStack.EMPTY;
    private final ItemStack[] noneStacks = new ItemStack[BUTTON_SLOT_COUNT];

    private final @Nullable ControllerSlot[] customSlots = new ControllerSlot[BUTTON_SLOT_COUNT];
    private final NonNullList<ItemStack> buttonStacks = NonNullList.withSize(BUTTON_SLOT_COUNT, ItemStack.EMPTY);

    private boolean sneakState;
    private boolean jumpContinuousState;
    private boolean executingButtonClick;

    public FakePlayerEnderChestContainer(ServerPlayer player) {
        this.player = player;
        this.ap = player.actionPack;
        this.selfUpdate();
    }

    public ServerPlayer getPlayer() {
        return this.player;
    }

    public static boolean isButtonSlot(int slot) {
        return slot >= 0 && slot < BUTTON_SLOT_COUNT;
    }

    public boolean isDefaultQuitSlot(int slot) {
        return slot == 26 && this.customSlots[26] == null;
    }

    public boolean isDropCommandSlot(int slot) {
        if (!isButtonSlot(slot)) {
            return false;
        }
        ControllerSlot custom = this.customSlots[slot];
        if (custom == null || custom.command() == null) {
            return false;
        }
        String trimmed = custom.command().trim();
        return trimmed.equals("drop")
            || trimmed.startsWith("drop ")
            || trimmed.equals("dropStack")
            || trimmed.startsWith("dropStack ");
    }

    private void rebuildDefaultTemplatesIfNeeded() {
        String lang = GcaTranslationHelper.currentLangTag();
        if (lang.equals(this.builtLangTag)) {
            return;
        }
        this.builtLangTag = lang;

        Component onArg = GcaTranslationHelper.tr("gca.button.on");
        Component offArg = GcaTranslationHelper.tr("gca.button.off");

        this.sneakOnStack = GcaTranslationHelper.createButtonStack(
            0,
            1,
            Items.BARRIER,
            GcaTranslationHelper.tr("gca.action.sneak", GcaTranslationHelper.ON_STYLE, onArg),
            List.of()
        );
        this.sneakOffStack = GcaTranslationHelper.createButtonStack(
            0,
            1,
            Items.STRUCTURE_VOID,
            GcaTranslationHelper.tr("gca.action.sneak", GcaTranslationHelper.OFF_STYLE, offArg),
            List.of()
        );

        this.jumpOnStack = GcaTranslationHelper.createButtonStack(
            1,
            1,
            Items.BARRIER,
            GcaTranslationHelper.tr("gca.action.jump_continuous", GcaTranslationHelper.ON_STYLE, onArg),
            List.of()
        );
        this.jumpOffStack = GcaTranslationHelper.createButtonStack(
            1,
            1,
            Items.STRUCTURE_VOID,
            GcaTranslationHelper.tr("gca.action.jump_continuous", GcaTranslationHelper.OFF_STYLE, offArg),
            List.of()
        );

        this.quitStack = GcaTranslationHelper.createButtonStack(
            26,
            1,
            Items.STRUCTURE_VOID,
            GcaTranslationHelper.tr("gca.action.quit", GcaTranslationHelper.OFF_STYLE, offArg),
            List.of()
        );

        Component noneText = GcaTranslationHelper.tr("gca.button.none", GcaTranslationHelper.WHITE_BOLD_STYLE);
        Item redPane = Items.STAINED_GLASS_PANE.red();
        for (int i = 0; i < BUTTON_SLOT_COUNT; i++) {
            this.noneStacks[i] = GcaTranslationHelper.createButtonStack(i, 1, redPane, noneText, List.of());
        }
    }

    public FakePlayerEnderChestContainer selfUpdate() {
        this.rebuildDefaultTemplatesIfNeeded();
        this.refreshButtons();
        this.syncButtons();
        return this;
    }

    public void refreshButtons() {
        this.rebuildDefaultTemplatesIfNeeded();
        Map<Integer, ControllerSlot> controllers = ControllerRegistry.getControllers(this.player);

        for (int slot = 0; slot < BUTTON_SLOT_COUNT; slot++) {
            ControllerSlot custom = controllers.get(slot + 1);
            this.customSlots[slot] = custom;
            if (custom != null) {
                Component descName = Component.literal(custom.desc()).withStyle(GcaTranslationHelper.CUSTOM_NAME_STYLE);
                Component cmdLore = Component.literal(custom.command()).withStyle(GcaTranslationHelper.COMMAND_TOOLTIP_STYLE);
                this.buttonStacks.set(
                    slot,
                    GcaTranslationHelper.createButtonStack(slot, 1, Items.STRUCTURE_VOID, descName, List.of(cmdLore))
                );
            } else if (slot == 0) {
                this.buttonStacks.set(0, this.sneakState ? this.sneakOnStack : this.sneakOffStack);
            } else if (slot == 1) {
                this.buttonStacks.set(1, this.jumpContinuousState ? this.jumpOnStack : this.jumpOffStack);
            } else if (slot == 26) {
                this.buttonStacks.set(26, this.quitStack);
            } else {
                this.buttonStacks.set(slot, this.noneStacks[slot]);
            }
        }
    }

    public void tick() {
        this.syncButtons();
    }

    public void syncButtons() {
        this.rebuildDefaultTemplatesIfNeeded();

        if (this.customSlots[0] == null) {
            boolean nextSneak = this.ap.isSneaking();
            if (this.sneakState != nextSneak || this.buttonStacks.get(0).isEmpty()) {
                this.sneakState = nextSneak;
                this.buttonStacks.set(0, nextSneak ? this.sneakOnStack : this.sneakOffStack);
            }
        }

        if (this.customSlots[1] == null) {
            Action jump = this.ap.getActions().get(ActionType.JUMP);
            boolean nextJumpContinuous = jump != null && !jump.done && jump.isContinuous();
            if (this.jumpContinuousState != nextJumpContinuous || this.buttonStacks.get(1).isEmpty()) {
                this.jumpContinuousState = nextJumpContinuous;
                this.buttonStacks.set(1, nextJumpContinuous ? this.jumpOnStack : this.jumpOffStack);
            }
        }
    }

    public void onExternalJumpActionStart() {
        if (this.executingButtonClick || this.customSlots[1] != null) {
            return;
        }
        this.jumpContinuousState = false;
        this.buttonStacks.set(1, this.jumpOffStack);
    }

    public void handleButtonClick(int slot, boolean rightClick) {
        handleButtonClick(slot, rightClick, null);
    }

    public void handleButtonClick(int slot, boolean rightClick, @Nullable ServerPlayer executor) {
        if (!isButtonSlot(slot) || rightClick) {
            return;
        }
        this.executingButtonClick = true;
        try {
            ControllerSlot custom = this.customSlots[slot];
            if (custom != null) {
                custom.execute(this.player, executor);
                return;
            }

            switch (slot) {
                case 0 -> {
                    boolean nextSneak = !this.ap.isSneaking();
                    this.sneakState = nextSneak;
                    this.ap.setSneaking(nextSneak);
                }
                case 1 -> {
                    if (!this.jumpContinuousState) {
                        this.jumpContinuousState = true;
                        this.ap.start(ActionType.JUMP, Action.continuous());
                    } else {
                        this.jumpContinuousState = false;
                        this.ap.start(ActionType.JUMP, Action.once());
                    }
                }
                case 26 -> {
                    if (this.player instanceof FakePlayer fakePlayer) {
                        fakePlayer.kill(Messenger.s("Killed"));
                    }
                }
                default -> {
                }
            }
        } finally {
            this.executingButtonClick = false;
            this.syncButtons();
        }
    }

    @Override
    public int getContainerSize() {
        return CONTAINER_SIZE;
    }

    @Override
    public boolean isEmpty() {
        return this.player.getEnderChestInventory().isEmpty();
    }

    @Override
    public ItemStack getItem(int slot) {
        if (isButtonSlot(slot)) {
            return this.buttonStacks.get(slot);
        }
        if (slot >= BUTTON_SLOT_COUNT && slot < CONTAINER_SIZE) {
            return this.player.getEnderChestInventory().getItem(slot - BUTTON_SLOT_COUNT);
        }
        return ItemStack.EMPTY;
    }

    @Override
    public ItemStack removeItem(int slot, int count) {
        if (slot >= BUTTON_SLOT_COUNT && slot < CONTAINER_SIZE) {
            return this.player.getEnderChestInventory().removeItem(slot - BUTTON_SLOT_COUNT, count);
        }
        return ItemStack.EMPTY;
    }

    @Override
    public ItemStack removeItemNoUpdate(int slot) {
        if (slot >= BUTTON_SLOT_COUNT && slot < CONTAINER_SIZE) {
            return this.player.getEnderChestInventory().removeItemNoUpdate(slot - BUTTON_SLOT_COUNT);
        }
        return ItemStack.EMPTY;
    }

    @Override
    public void setItem(int slot, ItemStack itemStack) {
        if (slot >= BUTTON_SLOT_COUNT && slot < CONTAINER_SIZE) {
            this.player.getEnderChestInventory().setItem(slot - BUTTON_SLOT_COUNT, itemStack);
        }
    }

    @Override
    public void setChanged() {
        this.player.getEnderChestInventory().setChanged();
    }

    @Override
    public boolean stillValid(Player viewer) {
        return this.player.isAlive()
            && !this.player.isRemoved()
            && viewer.level() == this.player.level()
            && viewer.distanceToSqr(this.player) <= 64.0;
    }

    @Override
    public boolean canPlaceItem(int slot, ItemStack itemStack) {
        return slot >= BUTTON_SLOT_COUNT && slot < CONTAINER_SIZE;
    }

    @Override
    public boolean canTakeItem(Container into, int slot, ItemStack itemStack) {
        return slot >= BUTTON_SLOT_COUNT && slot < CONTAINER_SIZE;
    }

    @Override
    public void clearContent() {
        this.player.getEnderChestInventory().clearContent();
    }

    // CraftBukkit / Paper Container methods

    @Override
    public List<ItemStack> getContents() {
        List<ItemStack> contents = new ArrayList<>(CONTAINER_SIZE);
        for (int i = 0; i < CONTAINER_SIZE; i++) {
            contents.add(this.getItem(i));
        }
        return contents;
    }

    @Override
    public void onOpen(CraftHumanEntity player) {
        this.viewers.add(player);
    }

    @Override
    public void onClose(CraftHumanEntity player) {
        this.viewers.remove(player);
    }

    @Override
    public List<HumanEntity> getViewers() {
        return this.viewers;
    }

    @Override
    public int getMaxStackSize() {
        return this.maxStack;
    }

    @Override
    public void setMaxStackSize(int size) {
        this.maxStack = size;
    }

    @Override
    public @Nullable InventoryHolder getOwner() {
        return this.player.getBukkitEntity();
    }

    @Override
    public @Nullable Location getLocation() {
        return this.player.getBukkitEntity().getLocation();
    }
}
