package org.leavesmc.leaves.bot;

import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Items;
import org.bukkit.craftbukkit.entity.CraftPlayer;
import org.leavesmc.leaves.LeavesConfig;

import java.util.function.Consumer;

/**
 * Sapling port of the Carpet, GCA and Leaves settings that affect fake players.
 * Values are read from leaves.yml on every access, matching Carpet's dynamic setting behaviour.
 */
public final class BotSettings {

    private static volatile Consumer<MinecraftServer> disableHandler = server -> {};

    private BotSettings() {
    }

    public static void setDisableHandler(Consumer<MinecraftServer> handler) {
        disableHandler = handler != null ? handler : (server -> {});
    }

    public static void handleDisabled(MinecraftServer server) {
        disableHandler.accept(server);
    }

    /** Leaves: master enable switch for fake players, default true. */
    public static boolean isEnabled() {
        return LeavesConfig.fakeplayer.enable;
    }

    /** Carpet: CarpetSettings.commandPlayer, default "ops". */
    public static String commandPlayer() {
        return LeavesConfig.fakeplayer.commandPlayer;
    }

    /** Carpet: CarpetSettings.allowSpawningOfflinePlayers, default true. */
    public static boolean allowSpawningOfflinePlayers() {
        return LeavesConfig.fakeplayer.allowSpawningOfflinePlayers;
    }

    /** Carpet: CarpetSettings.allowListingFakePlayers, default false. */
    public static boolean allowListingFakePlayers() {
        return LeavesConfig.fakeplayer.allowListingFakePlayers;
    }

    /** Sapling extension (from Leaves): fetch and cache Mojang skin textures for fake players. */
    public static boolean useSkinCache() {
        return LeavesConfig.fakeplayer.useSkinCache;
    }

    /** Sapling extension (from Leaves): always send fake-player entity data to same-dimension players regardless of tracking range, default false. */
    public static boolean alwaysSendData() {
        return LeavesConfig.fakeplayer.alwaysSendData;
    }

    /** Sapling extension (from Leaves): bots count as sleeping without a bed (fake sleeping). */
    public static boolean skipSleepCheck() {
        return LeavesConfig.fakeplayer.skipSleepCheck;
    }

    /** Sapling extension (from Leaves): fake players accumulate insomnia and spawn phantoms. */
    public static boolean spawnPhantom() {
        return LeavesConfig.fakeplayer.spawnPhantom;
    }

    /** Sapling extension (from Leaves): optional prefix for spawned fake player names. */
    public static String prefix() {
        return LeavesConfig.fakeplayer.prefix;
    }

    /** Sapling extension (from Leaves): optional suffix for spawned fake player names. */
    public static String suffix() {
        return LeavesConfig.fakeplayer.suffix;
    }

    /** Leaves BotUtil.getFullName: prefix + raw name + suffix. */
    public static String getFullName(String rawName) {
        return prefix() + rawName + suffix();
    }

    /** Leaves unable-fakeplayer-names: names that /player <name> spawn refuses to create. */
    public static boolean isUnableName(String name) {
        return LeavesConfig.fakeplayer.unableFakeplayerNames.contains(name);
    }

    /** Sapling extension (from Leaves): server-wide fake player limit (0/negative = unlimited). */
    public static int limit() {
        return LeavesConfig.fakeplayer.limit;
    }

    /** Sapling extension: default per-player limit when LuckPerms has no meta value (0/negative = unlimited). */
    public static int playerLimit() {
        return LeavesConfig.fakeplayer.playerLimit;
    }

    /** Sapling extension: LuckPerms meta key that provides per-player/group bot limits. */
    public static String luckPermsMetaKey() {
        return LeavesConfig.fakeplayer.luckPermsMetaKey;
    }

    /** GCA / Leaves: persist online fake players across server restarts, default false. */
    public static boolean isResident() {
        return LeavesConfig.fakeplayer.residentFakeplayer;
    }

    /** GCA: save and restore ActionPack actions when reloading resident/saved fake players, default true. */
    public static boolean reloadAction() {
        return LeavesConfig.fakeplayer.reloadAction;
    }

    /** GCA / Leaves: enable manual /bot save/add/load/remove/list commands, default false. */
    public static boolean canManualSaveAndLoad() {
        return LeavesConfig.fakeplayer.manualSaveAndLoad;
    }

    /** Leaves: independent simulation distance for fake players (-1 = inherit world, or 2..32). */
    public static int simulationDistance() {
        return LeavesConfig.fakeplayer.simulationDistance;
    }

    /** GCA / Leaves: whether fake players appear on the 1.21.6+/26.x Locator Bar, default true. */
    public static boolean enableLocatorBar() {
        return LeavesConfig.fakeplayer.enableLocatorBar;
    }

    /** Leaves: extra periodic health regeneration for fake players (HP/tick applied every 20gt), default 0.0. */
    public static double regenAmount() {
        return LeavesConfig.fakeplayer.regenAmount;
    }

    /** GCA / Leaves: right-click a fake player to open its 9x6 inventory & action GUI, default false. */
    public static boolean openFakePlayerInventory() {
        return LeavesConfig.fakeplayer.openFakeplayerInventory;
    }

    /** GCA: sneak+right-click a fake player to open its ender chest ("false", "true", "ender_chest"). */
    public static String openFakePlayerEnderChest() {
        return LeavesConfig.fakeplayer.openFakeplayerEnderChest;
    }

    /** GCA SettingUtil.openFakePlayerEnderChest: checks "true" or viewer holding an ender chest under "ender_chest". */
    public static boolean canOpenFakePlayerEnderChest(Player viewer) {
        String mode = openFakePlayerEnderChest();
        if ("true".equals(mode)) {
            return true;
        }
        return "ender_chest".equals(mode)
            && (viewer.getMainHandItem().is(Items.ENDER_CHEST) || viewer.getOffhandItem().is(Items.ENDER_CHEST));
    }

    /** GCA: automatically restock held items from inventory when stack size drops low, default false. */
    public static boolean autoReplenish() {
        return LeavesConfig.fakeplayer.autoReplenish;
    }

    /** GCA: allow auto-replenish and auto-replace-tool to draw items from shulker boxes in inventory, default false. */
    public static boolean autoReplenishFromShulkerBox() {
        return LeavesConfig.fakeplayer.autoReplenishFromShulkerBox;
    }

    /** GCA + Leaves: auto replace or stow low-durability tools ("false", "true", "keep"), default "false". */
    public static String autoReplaceTool() {
        return LeavesConfig.fakeplayer.autoReplaceTool;
    }

    public static boolean isAutoReplaceToolEnabled() {
        return !"false".equals(autoReplaceTool());
    }

    /** Sapling: whether fake players count toward server player count and max-players limit, default true. */
    public static boolean includeInPlayerCount() {
        return LeavesConfig.fakeplayer.includeInPlayerCount;
    }

    /** Sapling: whether fake players can unlock, broadcast and save advancements, default true. */
    public static boolean unlockAdvancements() {
        return LeavesConfig.fakeplayer.unlockAdvancements;
    }

    /** Sapling: dynamically expose Bukkit "NPC" metadata on fake players for plugin compatibility, default false. */
    public static boolean useNpcMetadata() {
        return LeavesConfig.fakeplayer.useNpcMetadata;
    }

    /** Sapling: whether non-admin players may only operate fake players they created themselves, default true. */
    public static boolean restrictToCreator() {
        return LeavesConfig.fakeplayer.restrictToCreator;
    }

    /** Applies the configured fake-player simulation distance (including -1 reset) via Paper/Moonrise hooks. */
    public static void applySimulationDistance(FakePlayer fake) {
        applySimulationDistance(fake, simulationDistance());
    }

    public static void applySimulationDistance(FakePlayer fake, int distance) {
        CraftPlayer bukkit = fake.getBukkitEntity();
        bukkit.setSimulationDistance(distance);
        // Moonrise clamps effective tick distance to loadViewDistance - 1 (world view-distance by default);
        // raise per-player view distance only when simulation-distance exceeds the world's view distance.
        if (distance > 0 && distance > bukkit.getWorld().getViewDistance()) {
            bukkit.setViewDistance(distance);
        } else {
            bukkit.setViewDistance(-1);
        }
    }

    public static void applySimulationDistanceToAll(int distance) {
        MinecraftServer server = MinecraftServer.getServer();
        if (server == null || server.getPlayerList() == null) {
            return;
        }
        for (ServerPlayer player : server.getPlayerList().getPlayers()) {
            if (player instanceof FakePlayer fake) {
                applySimulationDistance(fake, distance);
            }
        }
    }
}
