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
import net.minecraft.world.Container;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.SimpleMenuProvider;
import net.minecraft.world.entity.player.Player;
import org.bukkit.entity.HumanEntity;
import org.jspecify.annotations.Nullable;
import org.leavesmc.leaves.bot.BotSettings;
import org.leavesmc.leaves.bot.ControllerRegistry;
import org.leavesmc.leaves.bot.FakePlayer;
import org.leavesmc.leaves.bot.FakePlayerAccess;
import org.leavesmc.leaves.bot.storage.BotStorageTranslation;

import java.util.ArrayList;
import java.util.Map;
import java.util.WeakHashMap;

/**
 * Lifecycle & interaction coordinator for GCA/COA fake-player Inventory,
 * Ender Chest, and Extra Controller Panel GUIs.
 */
public final class FakePlayerGuiManager {

    private static final class BotGuiContainers {
        @Nullable FakePlayerInventoryContainer inventory;
        @Nullable FakePlayerEnderChestContainer enderChest;
    }

    private static final Map<FakePlayer, BotGuiContainers> CONTAINERS = new WeakHashMap<>();

    static {
        ControllerRegistry.setActionStartListener((player, type) -> {
            if (!(player instanceof FakePlayer fakePlayer)) {
                return;
            }
            BotGuiContainers entry = CONTAINERS.get(fakePlayer);
            if (entry == null) {
                return;
            }
            switch (type) {
                case ATTACK -> {
                    if (entry.inventory != null) {
                        entry.inventory.onExternalAttackActionStart();
                    }
                }
                case USE -> {
                    if (entry.inventory != null) {
                        entry.inventory.onExternalUseActionStart();
                    }
                }
                case JUMP -> {
                    if (entry.enderChest != null) {
                        entry.enderChest.onExternalJumpActionStart();
                    }
                }
                default -> {
                }
            }
        });
    }

    private FakePlayerGuiManager() {
    }

    /** Ensures class loading and {@link ControllerRegistry} action-start listener registration. */
    public static void init() {
    }

    public static FakePlayerInventoryContainer getOrCreateInventoryContainer(FakePlayer fakePlayer) {
        BotGuiContainers entry = CONTAINERS.computeIfAbsent(fakePlayer, k -> new BotGuiContainers());
        if (entry.inventory == null) {
            entry.inventory = new FakePlayerInventoryContainer(fakePlayer);
        }
        return entry.inventory;
    }

    public static FakePlayerEnderChestContainer getOrCreateEnderChestContainer(FakePlayer fakePlayer) {
        BotGuiContainers entry = CONTAINERS.computeIfAbsent(fakePlayer, k -> new BotGuiContainers());
        if (entry.enderChest == null) {
            entry.enderChest = new FakePlayerEnderChestContainer(fakePlayer);
        }
        return entry.enderChest;
    }

    /**
     * Handles right-click interaction on a {@link FakePlayer}, following GCA {@code PlayerMixin#openInventory}:
     * <ul>
     *   <li>Sneaking + {@link BotSettings#canOpenFakePlayerEnderChest(Player)} -> 6-row {@link FakePlayerControllerMenu} ({@code gca.player.ender_chest})</li>
     *   <li>Sneaking + {@link BotSettings#openFakePlayerInventory()} -> 3-row {@link FakePlayerControllerMenu} ({@code gca.player.other_controller})</li>
     *   <li>Not sneaking + {@link BotSettings#openFakePlayerInventory()} -> 6-row {@link FakePlayerInventoryMenu} ({@code gca.player.inventory})</li>
     *   <li>Otherwise -> {@link InteractionResult#PASS}</li>
     * </ul>
     */
    public static InteractionResult handleInteract(FakePlayer fakePlayer, Player viewer, InteractionHand hand) {
        if (fakePlayer == null || viewer == null || viewer.level().isClientSide()) {
            return InteractionResult.PASS;
        }
        if (!(viewer instanceof ServerPlayer serverViewer) || serverViewer == fakePlayer) {
            return InteractionResult.PASS;
        }
        if (!fakePlayer.isAlive() || fakePlayer.isRemoved()) {
            return InteractionResult.PASS;
        }

        if (serverViewer.isShiftKeyDown()) {
            boolean wantsEnderChest = BotSettings.canOpenFakePlayerEnderChest(serverViewer);
            boolean wantsController = BotSettings.openFakePlayerInventory();
            if (!wantsEnderChest && !wantsController) {
                return InteractionResult.PASS;
            }
            if (wantsEnderChest && FakePlayerAccess.canAccessInventory(serverViewer, fakePlayer)) {
                FakePlayerEnderChestContainer container = getOrCreateEnderChestContainer(fakePlayer).selfUpdate();
                if (!(serverViewer.containerMenu instanceof FakePlayerControllerMenu openMenu
                    && openMenu.getEnderChestContainer() == container
                    && openMenu.getRowCount() == 6)) {
                    serverViewer.openMenu(new SimpleMenuProvider(
                        (id, inv, p) -> FakePlayerControllerMenu.sixRows(id, inv, container),
                        GcaTranslationHelper.tr("gca.player.ender_chest", fakePlayer.getDisplayName())
                    ));
                }
                serverViewer.stopUsingItem();
                return InteractionResult.CONSUME;
            }
            if (wantsController && FakePlayerAccess.canControl(serverViewer, fakePlayer)) {
                FakePlayerEnderChestContainer container = getOrCreateEnderChestContainer(fakePlayer).selfUpdate();
                if (!(serverViewer.containerMenu instanceof FakePlayerControllerMenu openMenu
                    && openMenu.getEnderChestContainer() == container
                    && openMenu.getRowCount() == 3)) {
                    serverViewer.openMenu(new SimpleMenuProvider(
                        (id, inv, p) -> FakePlayerControllerMenu.threeRows(id, inv, container),
                        GcaTranslationHelper.tr("gca.player.other_controller", fakePlayer.getDisplayName())
                    ));
                }
                serverViewer.stopUsingItem();
                return InteractionResult.CONSUME;
            }
            serverViewer.sendSystemMessage(
                BotStorageTranslation.fmtTr("msg.sapling.bot.no_permission", fakePlayer.getGameProfile().name())
                    .copy().withStyle(net.minecraft.ChatFormatting.RED)
            );
            serverViewer.stopUsingItem();
            return InteractionResult.CONSUME;
        } else if (BotSettings.openFakePlayerInventory()) {
            if (!FakePlayerAccess.canAccessInventory(serverViewer, fakePlayer)) {
                serverViewer.sendSystemMessage(
                    BotStorageTranslation.fmtTr("msg.sapling.bot.no_permission", fakePlayer.getGameProfile().name())
                        .copy().withStyle(net.minecraft.ChatFormatting.RED)
                );
                serverViewer.stopUsingItem();
                return InteractionResult.CONSUME;
            }
            FakePlayerInventoryContainer container = getOrCreateInventoryContainer(fakePlayer).selfUpdate();
            if (!(serverViewer.containerMenu instanceof FakePlayerInventoryMenu openMenu
                && openMenu.getFakeContainer() == container)) {
                serverViewer.openMenu(new SimpleMenuProvider(
                    (id, inv, p) -> new FakePlayerInventoryMenu(id, inv, container),
                    GcaTranslationHelper.tr("gca.player.inventory", fakePlayer.getDisplayName())
                ));
            }
            serverViewer.stopUsingItem();
            return InteractionResult.CONSUME;
        }

        return InteractionResult.PASS;
    }

    /**
     * Ticks any active lazy GUI containers for {@code fakePlayer} while alive.
     * Zero overhead when no GUI has been opened for {@code fakePlayer}.
     */
    public static void tick(FakePlayer fakePlayer) {
        if (fakePlayer == null || !fakePlayer.isAlive()) {
            return;
        }
        BotGuiContainers entry = CONTAINERS.get(fakePlayer);
        if (entry == null) {
            return;
        }
        if (entry.inventory != null) {
            entry.inventory.tick();
        }
        if (entry.enderChest != null) {
            entry.enderChest.tick();
        }
    }

    /**
     * Closes any open viewer screens and removes cached GUI containers when {@code fakePlayer}
     * disconnects or dies.
     */
    public static void remove(FakePlayer fakePlayer) {
        if (fakePlayer == null) {
            return;
        }
        BotGuiContainers entry = CONTAINERS.remove(fakePlayer);
        if (entry != null) {
            closeViewers(entry.inventory);
            closeViewers(entry.enderChest);
        }
    }

    private static void closeViewers(@Nullable Container container) {
        if (container == null || container.getViewers().isEmpty()) {
            return;
        }
        for (HumanEntity viewer : new ArrayList<>(container.getViewers())) {
            viewer.closeInventory();
        }
    }
}
