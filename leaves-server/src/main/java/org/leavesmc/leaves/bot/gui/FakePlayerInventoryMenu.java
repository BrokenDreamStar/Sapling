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

import net.minecraft.core.component.DataComponents;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.ChestMenu;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.inventory.MenuType;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.equipment.Equippable;
import org.leavesmc.leaves.bot.FakePlayer;
import org.leavesmc.leaves.bot.FakePlayerAccess;

/**
 * 9x6 {@link ChestMenu} backing the GCA/COA fake-player inventory & action control GUI.
 * Intercepts all button clicks server-side (preventing item extraction) and routes
 * Shift+Click transfers to armor, offhand, or main backpack/hotbar slots cleanly.
 */
public class FakePlayerInventoryMenu extends ChestMenu {

    private final FakePlayerInventoryContainer fakeContainer;
    private long lastButtonClickTick = -1L;

    public FakePlayerInventoryMenu(int containerId, Inventory viewerInventory, FakePlayerInventoryContainer container) {
        super(MenuType.GENERIC_9x6, containerId, viewerInventory, container, 6);
        this.fakeContainer = container;
    }

    public FakePlayerInventoryContainer getFakeContainer() {
        return this.fakeContainer;
    }

    @Override
    public boolean stillValid(Player viewer) {
        if (!super.stillValid(viewer)) {
            return false;
        }
        if (viewer instanceof ServerPlayer serverViewer && this.fakeContainer.getPlayer() instanceof FakePlayer fakeTarget) {
            return FakePlayerAccess.canAccessInventory(serverViewer, fakeTarget);
        }
        return true;
    }

    @Override
    public void clicked(int slotIndex, int buttonNum, ContainerInput containerInput, Player viewer) {
        ServerPlayer serverViewer = viewer instanceof ServerPlayer sp ? sp : null;
        FakePlayer fakeTarget = this.fakeContainer.getPlayer() instanceof FakePlayer fp ? fp : null;
        if (serverViewer != null && fakeTarget != null) {
            if (!FakePlayerAccess.canAccessInventory(serverViewer, fakeTarget)) {
                serverViewer.closeContainer();
                return;
            }
            if (FakePlayerInventoryContainer.isButtonSlot(slotIndex)
                && !FakePlayerAccess.canControl(serverViewer, fakeTarget)) {
                serverViewer.closeContainer();
                return;
            }
        }
        if (FakePlayerInventoryContainer.isButtonSlot(slotIndex)) {
            if (containerInput == ContainerInput.QUICK_CRAFT) {
                return;
            }
            if (containerInput == ContainerInput.PICKUP && (buttonNum == 0 || buttonNum == 1)) {
                if (serverViewer != null && fakeTarget != null) {
                    fakeTarget.setController(serverViewer);
                }
                long currentTick = this.fakeContainer.getPlayer().level().getServer().getTickCount();
                if (currentTick != this.lastButtonClickTick) {
                    this.lastButtonClickTick = currentTick;
                    this.fakeContainer.handleButtonClick(slotIndex, buttonNum == 1);
                }
            } else {
                this.fakeContainer.syncButtons();
            }
            this.sendAllDataToRemote();
            return;
        }
        super.clicked(slotIndex, buttonNum, containerInput, viewer);
    }

    @Override
    public boolean canDragTo(Slot slot) {
        return !FakePlayerInventoryContainer.isButtonSlot(slot.index);
    }

    @Override
    public boolean canTakeItemForPickAll(ItemStack carried, Slot target) {
        return !FakePlayerInventoryContainer.isButtonSlot(target.index);
    }

    @Override
    public ItemStack quickMoveStack(Player viewer, int slotIndex) {
        if (viewer instanceof ServerPlayer serverViewer
            && this.fakeContainer.getPlayer() instanceof FakePlayer fakeTarget
            && !FakePlayerAccess.canAccessInventory(serverViewer, fakeTarget)) {
            serverViewer.closeContainer();
            return ItemStack.EMPTY;
        }
        if (slotIndex < 0 || slotIndex >= this.slots.size() || FakePlayerInventoryContainer.isButtonSlot(slotIndex)) {
            return ItemStack.EMPTY;
        }

        Slot slot = this.slots.get(slotIndex);
        if (slot == null || !slot.hasItem()) {
            return ItemStack.EMPTY;
        }

        ItemStack slotStack = slot.getItem();
        ItemStack originalCopy = slotStack.copy();

        if (slotIndex < FakePlayerInventoryContainer.CONTAINER_SIZE) {
            if (!this.moveItemStackTo(slotStack, FakePlayerInventoryContainer.CONTAINER_SIZE, this.slots.size(), true)) {
                return ItemStack.EMPTY;
            }
        } else {
            boolean moved;
            int targetArmorSlot = getTargetArmorGuiSlot(slotStack);
            if (targetArmorSlot != -1) {
                moved = this.moveItemStackTo(slotStack, targetArmorSlot, targetArmorSlot + 1, false);
                if (!slotStack.isEmpty()) {
                    moved |= this.moveItemStackTo(slotStack, 18, 54, false);
                }
            } else if (isOffhandPreferred(slotStack)) {
                moved = this.moveItemStackTo(slotStack, 7, 8, false);
                if (!slotStack.isEmpty()) {
                    moved |= this.moveItemStackTo(slotStack, 18, 54, false);
                }
            } else {
                moved = this.moveItemStackTo(slotStack, 18, 54, false);
            }

            if (!moved) {
                return ItemStack.EMPTY;
            }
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

    private static int getTargetArmorGuiSlot(ItemStack stack) {
        Equippable equippable = stack.get(DataComponents.EQUIPPABLE);
        if (equippable != null) {
            return switch (equippable.slot()) {
                case HEAD -> 1;
                case CHEST -> 2;
                case LEGS -> 3;
                case FEET -> 4;
                default -> -1;
            };
        }
        if (stack.is(Items.ELYTRA)) {
            return 2;
        }
        return -1;
    }

    private static boolean isOffhandPreferred(ItemStack stack) {
        return stack.has(DataComponents.FOOD)
            || stack.has(DataComponents.CONSUMABLE)
            || stack.has(DataComponents.DEATH_PROTECTION);
    }
}
