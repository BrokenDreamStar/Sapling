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

import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.ChestMenu;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.inventory.MenuType;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;
import org.leavesmc.leaves.bot.FakePlayer;
import org.leavesmc.leaves.bot.FakePlayerAccess;

/**
 * 9x3 (Extra Controller Panel only) or 9x6 (Extra Controller Panel + Ender Chest)
 * {@link ChestMenu} backing GCA's sneak+right-click fake-player GUI.
 */
public class FakePlayerControllerMenu extends ChestMenu {

    private final FakePlayerEnderChestContainer enderChestContainer;
    private long lastButtonClickTick = -1L;

    public FakePlayerControllerMenu(
        MenuType<?> menuType,
        int containerId,
        Inventory viewerInventory,
        FakePlayerEnderChestContainer container,
        int rows
    ) {
        super(menuType, containerId, viewerInventory, container, rows);
        this.enderChestContainer = container;
    }

    public static FakePlayerControllerMenu threeRows(
        int containerId,
        Inventory viewerInventory,
        FakePlayerEnderChestContainer container
    ) {
        return new FakePlayerControllerMenu(MenuType.GENERIC_9x3, containerId, viewerInventory, container, 3);
    }

    public static FakePlayerControllerMenu sixRows(
        int containerId,
        Inventory viewerInventory,
        FakePlayerEnderChestContainer container
    ) {
        return new FakePlayerControllerMenu(MenuType.GENERIC_9x6, containerId, viewerInventory, container, 6);
    }

    public FakePlayerEnderChestContainer getEnderChestContainer() {
        return this.enderChestContainer;
    }

    @Override
    public boolean stillValid(Player viewer) {
        if (!super.stillValid(viewer)) {
            return false;
        }
        if (viewer instanceof ServerPlayer serverViewer && this.enderChestContainer.getPlayer() instanceof FakePlayer fakeTarget) {
            return this.getRowCount() == 6
                ? FakePlayerAccess.canAccessInventory(serverViewer, fakeTarget)
                : FakePlayerAccess.canControl(serverViewer, fakeTarget);
        }
        return true;
    }

    @Override
    public void clicked(int slotIndex, int buttonNum, ContainerInput containerInput, Player viewer) {
        ServerPlayer serverViewer = viewer instanceof ServerPlayer sp ? sp : null;
        FakePlayer fakeTarget = this.enderChestContainer.getPlayer() instanceof FakePlayer fp ? fp : null;
        if (serverViewer != null && fakeTarget != null) {
            if (FakePlayerEnderChestContainer.isButtonSlot(slotIndex)) {
                boolean allowed;
                if (this.enderChestContainer.isDefaultQuitSlot(slotIndex)) {
                    allowed = FakePlayerAccess.canKill(serverViewer, fakeTarget);
                } else if (this.enderChestContainer.isDropCommandSlot(slotIndex)) {
                    allowed = FakePlayerAccess.canAccessInventory(serverViewer, fakeTarget);
                } else {
                    allowed = FakePlayerAccess.canControl(serverViewer, fakeTarget);
                }
                if (!allowed) {
                    serverViewer.closeContainer();
                    return;
                }
            } else {
                boolean allowed = this.getRowCount() == 6
                    ? FakePlayerAccess.canAccessInventory(serverViewer, fakeTarget)
                    : FakePlayerAccess.canControl(serverViewer, fakeTarget);
                if (!allowed) {
                    serverViewer.closeContainer();
                    return;
                }
            }
        }
        if (FakePlayerEnderChestContainer.isButtonSlot(slotIndex)) {
            if (containerInput == ContainerInput.QUICK_CRAFT) {
                return;
            }
            if (containerInput == ContainerInput.PICKUP && (buttonNum == 0 || buttonNum == 1)) {
                if (serverViewer != null && fakeTarget != null) {
                    fakeTarget.setController(serverViewer);
                }
                long currentTick = this.enderChestContainer.getPlayer().level().getServer().getTickCount();
                if (currentTick != this.lastButtonClickTick) {
                    this.lastButtonClickTick = currentTick;
                    this.enderChestContainer.handleButtonClick(slotIndex, buttonNum == 1, serverViewer);
                }
            } else {
                this.enderChestContainer.syncButtons();
            }
            this.sendAllDataToRemote();
            return;
        }
        super.clicked(slotIndex, buttonNum, containerInput, viewer);
    }

    @Override
    public boolean canDragTo(Slot slot) {
        return !FakePlayerEnderChestContainer.isButtonSlot(slot.index);
    }

    @Override
    public boolean canTakeItemForPickAll(ItemStack carried, Slot target) {
        return !FakePlayerEnderChestContainer.isButtonSlot(target.index);
    }

    @Override
    public ItemStack quickMoveStack(Player viewer, int slotIndex) {
        if (viewer instanceof ServerPlayer serverViewer
            && this.enderChestContainer.getPlayer() instanceof FakePlayer fakeTarget
            && this.getRowCount() == 6
            && !FakePlayerAccess.canAccessInventory(serverViewer, fakeTarget)) {
            serverViewer.closeContainer();
            return ItemStack.EMPTY;
        }
        if (slotIndex < 0 || slotIndex >= this.slots.size() || FakePlayerEnderChestContainer.isButtonSlot(slotIndex)) {
            return ItemStack.EMPTY;
        }

        // 3-row mode exposes only controller buttons (0..26) + viewer inventory (27..62).
        if (this.getRowCount() == 3) {
            return ItemStack.EMPTY;
        }

        // 6-row mode exposes controller buttons (0..26), ender chest (27..53), and viewer inventory (54..89).
        Slot slot = this.slots.get(slotIndex);
        if (slot == null || !slot.hasItem()) {
            return ItemStack.EMPTY;
        }

        ItemStack slotStack = slot.getItem();
        ItemStack originalCopy = slotStack.copy();

        if (slotIndex < FakePlayerEnderChestContainer.CONTAINER_SIZE) {
            if (!this.moveItemStackTo(slotStack, FakePlayerEnderChestContainer.CONTAINER_SIZE, this.slots.size(), true)) {
                return ItemStack.EMPTY;
            }
        } else if (!this.moveItemStackTo(
            slotStack,
            FakePlayerEnderChestContainer.BUTTON_SLOT_COUNT,
            FakePlayerEnderChestContainer.CONTAINER_SIZE,
            false
        )) {
            return ItemStack.EMPTY;
        }

        if (slotStack.isEmpty()) {
            slot.setByPlayer(ItemStack.EMPTY);
        } else {
            slot.setChanged();
        }

        if (slotStack.getCount() == originalCopy.getCount()) {
            return ItemStack.EMPTY;
        }

        return originalCopy;
    }
}
