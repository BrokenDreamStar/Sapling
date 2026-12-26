/*
 * This file is part of Sapling, ported from GugleCarpetAddition (GCA).
 * Source: https://github.com/Gu-ZT/gugle-carpet-addition
 *
 * The MIT License (MIT)
 *
 * Copyright (c) 2022 Gugle
 *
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
package org.leavesmc.leaves.bot.storage;

import net.minecraft.network.DisconnectionDetails;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import org.leavesmc.leaves.LeavesLogger;
import org.leavesmc.leaves.bot.BotSettings;
import org.leavesmc.leaves.bot.ControllerRegistry;
import org.leavesmc.leaves.bot.FakePlayer;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Lifecycle manager for resident fake players ({@code settings.fakeplayer.resident-fakeplayer}).
 * <p>
 * Ported from GCA's {@code FakePlayerResident} and extended with Paper/Leaves multiworld
 * load/unload hooks, synchronous shutdown disconnects (so {@code playerdata/<uuid>.dat},
 * vehicles, and ender pearls are cleanly persisted), and explicit death/kill/save removal.
 */
public final class FakePlayerResidentManager {

    private static final BotJsonStore<SavedBotEntry> RESIDENT_STORE =
        BotJsonStore.create("residents", SavedBotEntry.CODEC, false);

    private static final Set<UUID> EXPLICITLY_REMOVED_UUIDS = ConcurrentHashMap.newKeySet();
    private static final Set<String> UNLOADED_WORLD_RESIDENTS = ConcurrentHashMap.newKeySet();

    private static volatile boolean hooksRegistered = false;
    private static volatile boolean residentLoaded = false;

    static {
        init();
    }

    private FakePlayerResidentManager() {
    }

    /**
     * Registers decoupled runtime callbacks into {@link BotSettings} and {@link ControllerRegistry}.
     * Safe to call multiple times.
     */
    public static synchronized void init() {
        if (hooksRegistered) {
            return;
        }
        hooksRegistered = true;
        BotSettings.setDisableHandler(FakePlayerResidentManager::onFakePlayerSystemDisabled);
        ControllerRegistry.setSlotProvider(BotCommand::getControllerSlots);
    }

    /**
     * Called once after server worlds have loaded during startup.
     * Initializes JSON stores and respawns persisted resident bots whose target worlds are loaded.
     */
    public static void onServerLoaded(MinecraftServer server) {
        init();
        EXPLICITLY_REMOVED_UUIDS.clear();
        UNLOADED_WORLD_RESIDENTS.clear();
        BotCommand.initStores(server);
        RESIDENT_STORE.tryInit(server);
        residentLoaded = true;

        if (!BotSettings.isEnabled() || !BotSettings.isResident()) {
            return;
        }

        boolean applyAction = BotSettings.reloadAction();
        List<SavedBotEntry> entries = List.copyOf(RESIDENT_STORE.values());
        for (SavedBotEntry entry : entries) {
            if (server.getLevel(entry.dimension()) == null) {
                // Defer plugin/multiworld bots until onWorldLoaded fires for their dimension
                UNLOADED_WORLD_RESIDENTS.add(entry.name().toLowerCase(Locale.ROOT));
                continue;
            }
            spawnResidentEntry(server, entry, applyAction);
        }
    }

    /**
     * Called when an additional {@link ServerLevel} (such as a Bukkit/Multiverse plugin world)
     * finishes loading after server startup.
     */
    public static void onWorldLoaded(MinecraftServer server, ServerLevel level) {
        init();
        if (!residentLoaded || !BotSettings.isEnabled() || !BotSettings.isResident()) {
            return;
        }
        RESIDENT_STORE.tryInit(server);

        boolean applyAction = BotSettings.reloadAction();
        List<SavedBotEntry> entries = List.copyOf(RESIDENT_STORE.values());
        for (SavedBotEntry entry : entries) {
            if (!entry.dimension().equals(level.dimension())) {
                continue;
            }
            UNLOADED_WORLD_RESIDENTS.remove(entry.name().toLowerCase(Locale.ROOT));
            spawnResidentEntry(server, entry, applyAction);
        }
    }

    /**
     * Called right before a {@link ServerLevel} is unloaded (e.g. {@code CraftServer.unloadWorld}).
     * Snapshots resident fake players in that world and disconnects all fake players in that world
     * synchronously so the world can unload without lingering player entities.
     */
    public static void onWorldUnloading(ServerLevel level) {
        init();
        MinecraftServer server = level.getServer();
        List<FakePlayer> botsInWorld = new ArrayList<>();
        for (ServerPlayer player : level.players()) {
            if (player instanceof FakePlayer fake) {
                botsInWorld.add(fake);
            }
        }
        if (botsInWorld.isEmpty()) {
            return;
        }

        if (residentLoaded && BotSettings.isEnabled() && BotSettings.isResident()) {
            RESIDENT_STORE.tryInit(server);
            boolean saveAction = BotSettings.reloadAction();
            boolean updatedAny = false;
            for (FakePlayer fake : botsInWorld) {
                if (EXPLICITLY_REMOVED_UUIDS.contains(fake.getUUID()) || fake.isDeadOrDying()) {
                    continue;
                }
                String name = fake.getGameProfile().name();
                SavedBotEntry updated = SavedBotEntry.fromFakePlayer(
                    fake,
                    "Resident bot",
                    saveAction,
                    RESIDENT_STORE.getIgnoreCase(name)
                );
                RESIDENT_STORE.update(updated, false);
                UNLOADED_WORLD_RESIDENTS.add(name.toLowerCase(Locale.ROOT));
                updatedAny = true;
            }
            if (updatedAny) {
                RESIDENT_STORE.setDirty();
            }
        }

        Component reason = Component.literal("World unloaded");
        for (FakePlayer fake : botsInWorld) {
            disconnectSynchronously(fake, reason);
        }
    }

    /**
     * Snapshots currently online fake players into {@code residents.json} during periodic saves.
     * Guarded by {@code residentLoaded} so early {@code saveEverything} calls during {@code initServer()}
     * or late calls after {@link #onServerStopping(MinecraftServer)} never wipe {@code residents.json}.
     */
    public static void saveResidents(MinecraftServer server) {
        if (!residentLoaded || !BotSettings.isEnabled() || !BotSettings.isResident()) {
            return;
        }
        saveResidentsSnapshot(server);
    }

    /**
     * Called when a {@link FakePlayer} dies ({@code FakePlayer.die}), is explicitly killed via
     * {@code /player <name> kill}, or is manually saved-and-unloaded via {@code /bot save}.
     * Removes the bot from {@code residents.json} so it is not resurrected on next server restart.
     */
    public static void onFakePlayerRemovedExplicitly(FakePlayer fakePlayer) {
        EXPLICITLY_REMOVED_UUIDS.add(fakePlayer.getUUID());
        String name = fakePlayer.getGameProfile().name();
        UNLOADED_WORLD_RESIDENTS.remove(name.toLowerCase(Locale.ROOT));

        MinecraftServer server = fakePlayer.level().getServer();
        if (server != null && residentLoaded) {
            RESIDENT_STORE.tryInit(server);
            RESIDENT_STORE.removeIgnoreCase(name);
        }
    }

    /**
     * Called at the beginning of {@code MinecraftServer.stopServer()}.
     * Saves all online fake players to {@code residents.json} (when resident mode is enabled) and
     * then synchronously disconnects every online fake player so {@code PlayerList.remove} persists
     * {@code playerdata/<uuid>.dat} and unloads mounted vehicles and ender pearls cleanly.
     */
    public static void onServerStopping(MinecraftServer server) {
        try {
            if (residentLoaded && BotSettings.isEnabled() && BotSettings.isResident()) {
                saveResidentsSnapshot(server);
            }
        } finally {
            // Prevent any subsequent saveEverything() during stopServer() from overwriting residents.json
            residentLoaded = false;
        }

        disconnectAllFakePlayersSynchronously(
            server,
            Component.translatable("multiplayer.disconnect.server_shutdown")
        );

        BotSpawnHelper.clearSpawning();
        FakePlayer.clearSpawning();
        EXPLICITLY_REMOVED_UUIDS.clear();
        UNLOADED_WORLD_RESIDENTS.clear();
        RESIDENT_STORE.close();
        BotJsonStore.closeAll();
    }

    /**
     * Called when {@code settings.fakeplayer.enable} is changed to {@code false} at runtime.
     * Note that {@link BotSettings#isEnabled()} is already {@code false} when this callback runs.
     */
    public static void onFakePlayerSystemDisabled(MinecraftServer server) {
        if (server == null || server.getPlayerList() == null) {
            return;
        }
        if (residentLoaded && BotSettings.isResident()) {
            saveResidentsSnapshot(server);
        }
        disconnectAllFakePlayersSynchronously(server, Component.literal("Fakeplayer disabled"));
        BotSpawnHelper.clearSpawning();
        FakePlayer.clearSpawning();
        org.leavesmc.leaves.bot.item.FakePlayerAutoFish.clear();
    }

    public static void clearExplicitRemovalTracking(String name, UUID uuid) {
        EXPLICITLY_REMOVED_UUIDS.remove(uuid);
        if (name != null) {
            UNLOADED_WORLD_RESIDENTS.remove(name.toLowerCase(Locale.ROOT));
        }
    }

    static void disconnectSynchronously(FakePlayer fake, Component reason) {
        if (fake.getVehicle() instanceof Player) {
            fake.stopRiding();
        }
        for (Entity passenger : fake.getIndirectPassengers()) {
            if (passenger instanceof Player) {
                passenger.stopRiding();
            }
        }
        fake.connection.onDisconnect(new DisconnectionDetails(reason));
    }

    private static void disconnectAllFakePlayersSynchronously(MinecraftServer server, Component reason) {
        if (server.getPlayerList() == null) {
            return;
        }
        List<FakePlayer> onlineFakes = new ArrayList<>();
        for (ServerPlayer player : server.getPlayerList().getPlayers()) {
            if (player instanceof FakePlayer fake) {
                onlineFakes.add(fake);
            }
        }
        for (FakePlayer fake : onlineFakes) {
            disconnectSynchronously(fake, reason);
        }
    }

    private static void saveResidentsSnapshot(MinecraftServer server) {
        if (server == null || server.getPlayerList() == null) {
            return;
        }
        RESIDENT_STORE.tryInit(server);
        boolean saveAction = BotSettings.reloadAction();

        Map<String, SavedBotEntry> merged = new LinkedHashMap<>();

        // 1. Snapshot all currently online (non-dying, non-explicitly-removed) FakePlayers
        for (ServerPlayer player : server.getPlayerList().getPlayers()) {
            if (!(player instanceof FakePlayer fake)) {
                continue;
            }
            if (EXPLICITLY_REMOVED_UUIDS.contains(fake.getUUID()) || fake.isDeadOrDying()) {
                continue;
            }
            String name = fake.getGameProfile().name();
            SavedBotEntry entry = SavedBotEntry.fromFakePlayer(
                fake,
                "Resident bot",
                saveAction,
                RESIDENT_STORE.getIgnoreCase(name)
            );
            merged.put(name.toLowerCase(Locale.ROOT), entry);
        }

        // 2. Preserve entries whose async Mojang profile/skin resolution is still in flight
        //    or whose target dimension is currently unloaded (e.g. plugin multiworld).
        for (SavedBotEntry existing : RESIDENT_STORE.values()) {
            String key = existing.name().toLowerCase(Locale.ROOT);
            if (merged.containsKey(key)) {
                continue;
            }
            boolean inFlight = BotSpawnHelper.isSpawningOrFakeSpawning(existing.name());
            boolean worldUnloaded = server.getLevel(existing.dimension()) == null
                || UNLOADED_WORLD_RESIDENTS.contains(key);
            if (inFlight || worldUnloaded) {
                merged.put(key, existing);
            }
        }

        RESIDENT_STORE.set(merged.values());
    }

    private static void spawnResidentEntry(MinecraftServer server, SavedBotEntry entry, boolean applyAction) {
        if (BotSpawnHelper.isSpawningOrFakeSpawning(entry.name())) {
            LeavesLogger.LOGGER.warn("Resident fake player {} is already logging in", entry.name());
            return;
        }
        if (server.getPlayerList().getPlayerByName(entry.name()) != null) {
            LeavesLogger.LOGGER.warn("Resident fake player {} is already online", entry.name());
            return;
        }

        SavedBotEntry withExecutors = entry.withExecutors(BotCommand.getSavedBot(server, entry.name()));
        if (!BotSpawnHelper.spawnBot(server, withExecutors, true, applyAction, null)) {
            LeavesLogger.LOGGER.warn("Resident fake player {} could not be loaded", entry.name());
        }
    }
}
